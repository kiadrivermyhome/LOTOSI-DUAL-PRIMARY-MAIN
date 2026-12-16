#!/usr/bin/env python3
"""Fail-closed Android platform security baseline checks for LOTOSI."""
from __future__ import annotations

import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID = "{http://schemas.android.com/apk/res/android}"
DOMAINS = ("root", "file", "database", "sharedpref", "external")


class SecurityBaselineError(ValueError):
    pass


def require(condition: bool, message: str) -> None:
    if not condition:
        raise SecurityBaselineError(message)


def parse_xml(path: Path) -> ET.Element:
    require(path.is_file(), f"missing required file: {path}")
    try:
        return ET.parse(path).getroot()
    except ET.ParseError as error:
        raise SecurityBaselineError(f"invalid XML {path}: {error}") from error


def verify(root: Path) -> list[str]:
    checks: list[str] = []
    manifest = parse_xml(root / "app/src/main/AndroidManifest.xml")
    application = manifest.find("application")
    require(application is not None, "AndroidManifest.xml must declare application")
    require(application.get(ANDROID + "allowBackup") == "false",
            "Android allowBackup must be false")
    require(application.get(ANDROID + "usesCleartextTraffic") == "false",
            "Android cleartext traffic must be explicitly disabled")
    require(application.get(ANDROID + "networkSecurityConfig") == "@xml/network_security_config",
            "application must use the checked network security configuration")
    require(application.get(ANDROID + "fullBackupContent") == "@xml/backup_rules",
            "Android full backup exclusions must be declared")
    require(application.get(ANDROID + "dataExtractionRules") == "@xml/data_extraction_rules",
            "Android cloud/device transfer exclusions must be declared")
    require(application.get(ANDROID + "theme") == "@style/LOTOSITheme",
            "application must use the LOTOSI dark theme")
    checks.append("Manifest disables OS backup and cleartext; explicit network/theme policy is wired")

    permissions = {
        item.get(ANDROID + "name")
        for item in manifest.findall("uses-permission")
    }
    require(permissions == {
        "android.permission.INTERNET",
        "android.permission.ACCESS_NETWORK_STATE",
    }, f"unexpected Android permissions: {sorted(permissions)}")

    components = [
        element for element in list(application)
        if element.tag in {"activity", "activity-alias", "service", "receiver", "provider"}
    ]
    exported = []
    for component in components:
        name = component.get(ANDROID + "name", "")
        exported_value = component.get(ANDROID + "exported")
        has_intent_filter = component.find("intent-filter") is not None
        require(not has_intent_filter or exported_value in {"true", "false"},
                f"component {name} with an intent filter must declare exported explicitly")
        if exported_value == "true":
            exported.append((component.tag, name, has_intent_filter))
    require(exported == [("activity", ".MainActivity", True)],
            f"only the launcher MainActivity may be exported; found {exported}")
    activity = application.find("activity")
    require(activity is not None, "launcher MainActivity is missing")
    actions = [item.get(ANDROID + "name") for item in activity.findall("intent-filter/action")]
    categories = [item.get(ANDROID + "name") for item in activity.findall("intent-filter/category")]
    require("android.intent.action.MAIN" in actions and
            "android.intent.category.LAUNCHER" in categories,
            "the sole exported activity must be the app launcher")
    checks.append("Only the launcher Activity is exported; permissions remain minimal")

    network = parse_xml(root / "app/src/main/res/xml/network_security_config.xml")
    base = network.find("base-config")
    require(base is not None and base.get("cleartextTrafficPermitted") == "false",
            "network security base-config must deny cleartext")
    anchors = base.find("trust-anchors")
    require(anchors is not None, "system trust anchors must be configured explicitly")
    cert_sources = {item.get("src") for item in anchors.findall("certificates")}
    require(cert_sources == {"system"},
            f"only system CA trust is allowed; found {cert_sources}")
    require(network.find("debug-overrides") is None,
            "debug trust overrides must not be present")
    transport_path = root / "app/src/main/java/com/lotosi/app/data/ApprovedPrimarySourceHttpClient.kt"
    require(transport_path.is_file(), "approved primary-source HTTPS client is missing")
    transport = transport_path.read_text(encoding="utf-8")
    require('url.protocol.equals("https", true)' in transport,
            "provider transport must require HTTPS at each request/redirect")
    require('.followRedirects(false)' in transport and
            '.followSslRedirects(false)' in transport and
            "isAllowed(destination, allowed)" in transport,
            "provider redirects must be disabled by default and validated hop by hop")
    require('host.endsWith(".$it")' in transport,
            "provider host allowlist must reject lookalike domains")
    checks.append("Network security rejects cleartext, untrusted CAs and unapproved provider hosts")

    backup = parse_xml(root / "app/src/main/res/xml/backup_rules.xml")
    backup_excludes = {
        (item.get("domain"), item.get("path"))
        for item in backup.findall("exclude")
    }
    require({(domain, ".") for domain in DOMAINS}.issubset(backup_excludes),
            "legacy full-backup rules must exclude all app data domains")

    extraction = parse_xml(root / "app/src/main/res/xml/data_extraction_rules.xml")
    for section_name in ("cloud-backup", "device-transfer"):
        section = extraction.find(section_name)
        require(section is not None, f"missing {section_name} extraction rules")
        excludes = {
            (item.get("domain"), item.get("path"))
            for item in section.findall("exclude")
        }
        require({(domain, ".") for domain in DOMAINS}.issubset(excludes),
                f"{section_name} must exclude all app data domains")
    checks.append("Cloud backup and device transfer exclude all app-private data")

    styles = parse_xml(root / "app/src/main/res/values/styles.xml")
    theme = next((style for style in styles.findall("style")
                  if style.get("name") == "LOTOSITheme"), None)
    require(theme is not None, "LOTOSITheme must exist")
    require(theme.get("parent") == "@android:style/Theme.Material.NoActionBar",
            "LOTOSITheme must use the dark Material parent")
    values = {
        item.get("name"): (item.text or "").strip()
        for item in theme.findall("item")
    }
    require(values.get("android:colorAccent") == "#00D3FF",
            "dialog/control accent must match the cyan UI palette")
    require(values.get("android:windowBackground") == "#030B1D",
            "dialog/window background must match the navy UI palette")
    require("android:statusBarColor" not in values and
            "android:navigationBarColor" not in values,
            "API 35+ system bars must not rely on disabled/deprecated theme colors")

    activity_path = root / "app/src/main/java/com/lotosi/app/MainActivity.kt"
    require(activity_path.is_file(), "launcher Activity system-bar policy is missing")
    activity_source = activity_path.read_text(encoding="utf-8")
    require("WindowCompat.setDecorFitsSystemWindows(window, false)" in activity_source,
            "Android 15+ must use the edge-to-edge WindowCompat path")
    require("isAppearanceLightStatusBars = false" in activity_source and
            "isAppearanceLightNavigationBars = false" in activity_source,
            "system bars must use light icons on dark surfaces")
    require("ViewCompat.setOnApplyWindowInsetsListener" in activity_source and
            "WindowInsetsCompat.Type.systemBars()" in activity_source and
            "WindowInsetsCompat.Type.displayCutout()" in activity_source and
            "view.setPadding(" in activity_source,
            "edge-to-edge content must apply system-bar and display-cutout safe insets")
    checks.append("Native dialogs and system bars use the navy/cyan theme with safe edge-to-edge insets")

    gradle = (root / "app/build.gradle.kts").read_text(encoding="utf-8")
    min_sdk = re.search(r"(?m)^\s*minSdk\s*=\s*(\d+)\s*$", gradle)
    target_sdk = re.search(r"(?m)^\s*targetSdk\s*=\s*(\d+)\s*$", gradle)
    require(min_sdk and int(min_sdk.group(1)) >= 30,
            "minimum supported Android version must remain API 30+")
    require(target_sdk and int(target_sdk.group(1)) >= 35,
            "target Android SDK must remain API 35+")
    release = re.search(r'getByName\("release"\)\s*\{([^}]+)\}', gradle, re.DOTALL)
    require(release is not None, "release build hardening block is missing")
    release_block = release.group(1)
    for setting in ("isDebuggable = false", "isJniDebuggable = false",
                    "isMinifyEnabled = true", "isShrinkResources = true"):
        require(setting in release_block, f"release build must set: {setting}")
    require((root / "app/proguard-rules.pro").is_file(),
            "release shrinker rules are missing")
    release_signing = re.search(
        r'create\("productionRelease"\)\s*\{([^}]+)\}', gradle, re.DOTALL
    )
    require(release_signing is not None,
            "separate production Release signing configuration is missing")
    release_signing_block = release_signing.group(1)
    for setting in ("storeFile = releaseKeystoreFile!!", "storeType = \"JKS\"",
                    "storePassword = releaseStorePassword!!", "keyAlias = releaseKeyAlias!!",
                    "keyPassword = releaseKeyPassword!!"):
        require(setting in release_signing_block,
                f"production Release signing config must set: {setting}")
    require('signingConfig = signingConfigs.getByName("productionRelease")' in release_block,
            "Release build must use the separate production signing config")
    release_workflow_path = root / ".github/workflows/main.yml"
    require(release_workflow_path.is_file(), "Android CI workflow is missing")
    release_workflow = release_workflow_path.read_text(encoding="utf-8")
    for secret in ("LOTOSI_RELEASE_KEYSTORE_BASE64", "LOTOSI_RELEASE_STORE_PASSWORD",
                   "LOTOSI_RELEASE_KEY_ALIAS", "LOTOSI_RELEASE_KEY_PASSWORD",
                   "LOTOSI_RELEASE_CERT_SHA256"):
        require(f"secrets.{secret}" in release_workflow,
                f"Android CI must connect the {secret} Actions Secret")
    for step in ("Prepare separate LOTOSI production Release signing material",
                 "Build signed hardened Release APK",
                 "Verify Release APK signature, checksum alignment and key separation"):
        require(step in release_workflow,
                f"Android CI Release signing step is missing: {step}")
    require("app/build/outputs/apk/release/*.apk" in release_workflow,
            "signed Release APK must be included in the CI artifact")
    codeql_workflow_path = root / ".github/workflows/codeql.yml"
    require(codeql_workflow_path.is_file(), "CodeQL workflow is missing")
    codeql_workflow = codeql_workflow_path.read_text(encoding="utf-8")
    require("security-events: write" in codeql_workflow,
            "CodeQL workflow must have security-events: write to satisfy the main ruleset code-scanning gate")
    require('upload: always' in codeql_workflow,
            "CodeQL SARIF must be uploaded to repository code scanning for the main ruleset")
    require('output: codeql-results' in codeql_workflow and
            'path: codeql-results/' in codeql_workflow and
            'name: LOTOSI-CodeQL-SARIF' in codeql_workflow,
            "CodeQL SARIF must also be retained as an Actions artifact")
    checks.append("CodeQL Java/Kotlin results are uploaded to repository code scanning and retained as a SARIF Actions artifact")

    checks.append("Android API floor and hardened R8 release configuration verified")
    return checks


def main() -> int:
    repo_root = Path(__file__).resolve().parents[2]
    try:
        checks = verify(repo_root)
    except (OSError, SecurityBaselineError) as error:
        print(f"ANDROID SECURITY FAIL: {error}", file=sys.stderr)
        return 1
    for check in checks:
        print(f"PASS: {check}")
    print("PASS: LOTOSI Android platform security baseline")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
