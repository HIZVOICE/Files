package com.hizvoice.filemanger.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** V1.5.13: update version compare + Recent Android-folder rule. */
class UpdateCheckerTest {

    @Test
    fun versionCompareIsNumeric() {
        assertTrue(UpdateChecker.compareVersions("1.5.13", "1.5.9") > 0)
        assertTrue(UpdateChecker.compareVersions("v1.6", "1.5.13") > 0)
        assertTrue(UpdateChecker.compareVersions("1.5.13", "1.5.13") == 0)
        assertTrue(UpdateChecker.compareVersions("1.5.12", "1.5.13") < 0)
    }

    @Test
    fun androidFolderPathsAreHiddenFromRecent() {
        assertTrue(
            FileRepository.isInAndroidFolder(
                "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/a.jpg"
            )
        )
        assertTrue(
            FileRepository.isInAndroidFolder("/storage/1234-ABCD/Android/data/x.png")
        )
        assertTrue(
            FileRepository.isInAndroidFolder("/storage/emulated/0/Download/android/x.jpg")
        )
        assertFalse(
            FileRepository.isInAndroidFolder("/storage/emulated/0/Download/Files-V1.5.13.apk")
        )
        assertFalse(
            FileRepository.isInAndroidFolder("/storage/emulated/0/DCIM/Camera/IMG_1.jpg")
        )
        assertFalse(
            FileRepository.isInAndroidFolder("/storage/emulated/0/Pictures/AndroidArt/x.jpg")
        )
    }
}
