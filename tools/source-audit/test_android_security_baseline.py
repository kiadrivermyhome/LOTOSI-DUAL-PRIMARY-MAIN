#!/usr/bin/env python3
"""Regression tests for LOTOSI Android platform security policy."""
from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

from verify_android_security_baseline import SecurityBaselineError, verify


MANIFEST = """<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <application android:allowBackup="false"
        android:fullBackupContent="@xml/backup_rules"
        android:dataExtractionRules="@xml/data_extraction_rules"
        android:usesCleartextTraffic="false"
        android:networkSecurityConfig="@xml/network_security_config"
        android:theme="@style/LOTOSITheme">
        <activity android:name=".MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>"""

NETWORK = """<network-security-config>
    <base-config cleartextTrafficPermitted="false">
        <trust-anchors><certificates src="system" /></trust-anchors>
    </base-config>
</network-security-config>"""

BACKUP = """<full-backup-content>
    <exclude domain="root" path="."/><exclude domain="file" path="."/>
    <exclude domain="database" path="."/><exclude domain="sharedpref" path="."/>
    <exclude domain="external" path="."/>
</full-backup-content>"""

EXTRACTION = """<data-extraction-rules>
    <cloud-backup disableIfNoEncryptionCapabilities="true">
        <exclude domain="root" path="."/><exclude domain="file" path="."/>
        <exclude domain="database" path="."/><exclude domain="sharedpref" path="."/>
        <exclude domain="external" path="."/>
    </cloud-backup>
    <device-transfer>
        <exclude domain="root" path="."/><exclude domain="file" path="."/>
        <exclude domain="database" path="."/><exclude domain="sharedpref" path="."/>
        <exclude domain="external" path="."/>
    </device-transfer>
</data-extraction-rules>"""

STYLES = """<resources>
    <style name="LOTOSITheme" parent="@android:style/Theme.Material.NoActionBar">
        <item name="android:colorAccent">#00D3FF</item>
        <item name="android:windowBackground">#030B1D</item>
    </style>
</resources>"""

MAIN_ACTIVITY = """WindowCompat.setDecorFitsSystemWindows(window, false)
WindowCompat.getInsetsController(window, window.decorView).apply {
    isAppearanceLightStatusBars = false
    isAppearanceLightNavigationBars = false
}
ViewCompat.setOnApplyWindowInsetsListener(screen.root) { view, insets ->
    val safeInsets = insets.getInsets(
        WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
    )
    view.setPadding(safeInsets.left, safeInsets.top, safeInsets.right, safeInsets.bottom)
    insets
}
"""

GRADLE = """android {
    defaultConfig {
        minSdk = 30
        targetSdk = 35
    }
    signingConfigs {
        create("productionRelease") {
            storeFile = releaseKeystoreFile!!
            storeType = "JKS"
            storePassword = releaseStorePassword!!
            keyAlias = releaseKeyAlias!!
            keyPassword = releaseKeyPassword!!
        }
    }
    buildTypes {
        getByName("release") {
            isDebuggable = false
            isJniDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("productionRelease")
        }
    }
}
"""


class AndroidSecurityBaselineTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        (self.root / "app/src/main/res/xml").mkdir(parents=True)
        (self.root / "app/src/main/res/values").mkdir(parents=True)
        (self.root / "app").mkdir(exist_ok=True)
        (self.root / "app/src/main/AndroidManifest.xml").write_text(MANIFEST, encoding="utf-8")
        (self.root / "app/src/main/res/xml/network_security_config.xml").write_text(NETWORK, encoding="utf-8")
        (self.root / "app/src/main/res/xml/backup_rules.xml").write_text(BACKUP, encoding="utf-8")
        (self.root / "app/src/main/res/xml/data_extraction_rules.xml").write_text(EXTRACTION, encoding="utf-8")
        (self.root / "app/src/main/res/values/styles.xml").write_text(STYLES, encoding="utf-8")
        activity_path = self.root / "app/src/main/java/com/lotosi/app/MainActivity.kt"
        activity_path.parent.mkdir(parents=True, exist_ok=True)
        activity_path.write_text(MAIN_ACTIVITY, encoding="utf-8")
        (self.root / "app/build.gradle.kts").write_text(GRADLE, encoding="utf-8")
        (self.root / "app/proguard-rules.pro").write_text("# worker keep rule\n", encoding="utf-8")
        (self.root / ".github/workflows").mkdir(parents=True, exist_ok=True)
        (self.root / ".github/workflows/codeql.yml").write_text(
            "security-events: write\n"
            "output: codeql-results\n"
            "upload: always\n"
            "name: LOTOSI-CodeQL-SARIF\n"
            "path: codeql-results/\n",
            encoding="utf-8"
        )
        (self.root / ".github/workflows/main.yml").write_text(
            "secrets.LOTOSI_RELEASE_KEYSTORE_BASE64\\n"
            "secrets.LOTOSI_RELEASE_STORE_PASSWORD\\n"
            "secrets.LOTOSI_RELEASE_KEY_ALIAS\\n"
            "secrets.LOTOSI_RELEASE_KEY_PASSWORD\\n"
            "secrets.LOTOSI_RELEASE_CERT_SHA256\\n"
            "Prepare separate LOTOSI production Release signing material\\n"
            "Build signed hardened Release APK\\n"
            "Verify Release APK signature, checksum alignment and key separation\\n"
            "gradle --no-daemon :app:assembleRelease\\n"
            "app/build/outputs/apk/release/*.apk\\n",
            encoding="utf-8"
        )
        transport_path = self.root / "app/src/main/java/com/lotosi/app/data/ApprovedPrimarySourceHttpClient.kt"
        transport_path.parent.mkdir(parents=True)
        transport_path.write_text(
            'url.protocol.equals("https", true)\n'
            '.followRedirects(false)\n'
            '.followSslRedirects(false)\n'
            'isAllowed(destination, allowed)\n'
            'host.endsWith(".$it")\n',
            encoding="utf-8"
        )

    def tearDown(self):
        self.temp.cleanup()

    def test_valid_dark_tls_and_backup_policy_passes(self):
        checks = verify(self.root)
        self.assertGreaterEqual(len(checks), 5)

    def test_system_bars_must_keep_light_icons_on_dark_surfaces(self):
        path = self.root / "app/src/main/java/com/lotosi/app/MainActivity.kt"
        path.write_text(
            MAIN_ACTIVITY.replace("isAppearanceLightStatusBars = false",
                                  "isAppearanceLightStatusBars = true"),
            encoding="utf-8"
        )
        with self.assertRaisesRegex(SecurityBaselineError, "light icons"):
            verify(self.root)

    def test_edge_to_edge_must_apply_safe_insets(self):
        path = self.root / "app/src/main/java/com/lotosi/app/MainActivity.kt"
        path.write_text(
            MAIN_ACTIVITY.replace("ViewCompat.setOnApplyWindowInsetsListener", "ViewCompat.listenerRemoved"),
            encoding="utf-8"
        )
        with self.assertRaisesRegex(SecurityBaselineError, "safe insets"):
            verify(self.root)

    def test_cleartext_traffic_is_rejected(self):
        path = self.root / "app/src/main/AndroidManifest.xml"
        path.write_text(MANIFEST.replace('android:usesCleartextTraffic="false"',
                                         'android:usesCleartextTraffic="true"'), encoding="utf-8")
        with self.assertRaisesRegex(SecurityBaselineError, "cleartext"):
            verify(self.root)

    def test_user_ca_trust_is_rejected(self):
        path = self.root / "app/src/main/res/xml/network_security_config.xml"
        path.write_text(NETWORK.replace('src="system"', 'src="user"'), encoding="utf-8")
        with self.assertRaisesRegex(SecurityBaselineError, "system CA"):
            verify(self.root)

    def test_os_backup_enablement_is_rejected(self):
        path = self.root / "app/src/main/AndroidManifest.xml"
        path.write_text(MANIFEST.replace('android:allowBackup="false"',
                                         'android:allowBackup="true"'), encoding="utf-8")
        with self.assertRaisesRegex(SecurityBaselineError, "allowBackup"):
            verify(self.root)

    def test_additional_exported_component_is_rejected(self):
        path = self.root / "app/src/main/AndroidManifest.xml"
        changed = MANIFEST.replace(
            "    </application>",
            '        <receiver android:name=".UnexpectedReceiver" android:exported="true" />\n    </application>'
        )
        path.write_text(changed, encoding="utf-8")
        with self.assertRaisesRegex(SecurityBaselineError, "only the launcher"):
            verify(self.root)

    def test_provider_transport_must_require_https(self):
        path = self.root / "app/src/main/java/com/lotosi/app/data/ApprovedPrimarySourceHttpClient.kt"
        path.write_text(
            path.read_text(encoding="utf-8").replace(
                'url.protocol.equals("https", true)', 'url.protocol.equals("http", true)'
            ),
            encoding="utf-8"
        )
        with self.assertRaisesRegex(SecurityBaselineError, "require HTTPS"):
            verify(self.root)

    def test_release_minification_cannot_be_disabled(self):
        path = self.root / "app/build.gradle.kts"
        path.write_text(GRADLE.replace("isMinifyEnabled = true", "isMinifyEnabled = false"), encoding="utf-8")
        with self.assertRaisesRegex(SecurityBaselineError, "isMinifyEnabled"):
            verify(self.root)

    def test_release_cannot_use_a_debug_or_missing_production_signing_config(self):
        path = self.root / "app/build.gradle.kts"
        path.write_text(
            GRADLE.replace('create("productionRelease") {', 'create("debugOnly") {')
                  .replace('signingConfig = signingConfigs.getByName("productionRelease")',
                           'signingConfig = signingConfigs.getByName("debugOnly")'),
            encoding="utf-8"
        )
        with self.assertRaisesRegex(SecurityBaselineError, "production Release signing"):
            verify(self.root)


if __name__ == "__main__":
    unittest.main(verbosity=2)
