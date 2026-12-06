package com.automattic.simplenote.utils

import android.app.Application
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowWebView

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class BrowserUtilsTest {

    @Before
    fun setUp() {
        BrowserUtils.resetIsWebViewInstalledForTesting()
    }

    @Test
    fun isWebViewInstalledWhenInstalled() {
        ShadowWebView.setCurrentWebViewPackage(PackageInfo().apply { packageName = "com.google.android.webview" })
        assertTrue(BrowserUtils.isWebViewInstalled(ApplicationProvider.getApplicationContext()))
    }

    @Test
    fun isWebViewInstalledWhenNotInstalled() {
        ShadowWebView.setCurrentWebViewPackage(null)
        assertFalse(BrowserUtils.isWebViewInstalled(ApplicationProvider.getApplicationContext()))
    }

    @Test
    fun isWebViewInstalledCachesResult() {
        ShadowWebView.setCurrentWebViewPackage(PackageInfo().apply { packageName = "com.google.android.webview" })
        assertTrue(BrowserUtils.isWebViewInstalled(ApplicationProvider.getApplicationContext()))

        // Subsequent call with modified shadow package should still return cached result
        ShadowWebView.setCurrentWebViewPackage(null)
        assertTrue(BrowserUtils.isWebViewInstalled(ApplicationProvider.getApplicationContext()))
    }
}
