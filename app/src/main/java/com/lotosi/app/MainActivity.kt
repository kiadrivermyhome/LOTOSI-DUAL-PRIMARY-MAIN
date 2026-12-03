package com.lotosi.app

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(
            TextView(this).apply {
                text = "LOTOSI\n\nClean application foundation is installed.\nPrimary-source verification core is ready for integration."
                textSize = 18f
                setPadding(32, 48, 32, 32)
            }
        )
    }
}
