package com.virtualscreen.glasses

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

/** Shown by Android when the user asks why the app wants health data. */
class PrivacyActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            setText(R.string.privacy)
            textSize = 18f
            setPadding(48, 200, 48, 48)
        })
    }
}
