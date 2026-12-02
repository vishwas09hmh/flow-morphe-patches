package com.vishwas09hmh.morphe.flow.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

internal object Constants {
    const val ORIGINAL_PACKAGE_NAME = "io.github.aedev.flow"
    const val DEFAULT_PATCHED_PACKAGE_NAME = "com.vishwas09hmh.flow"

    const val MICROG_RE_PACKAGE_NAME = "app.revanced.android.gms"
    val MICROG_QUERY_PACKAGES = listOf(
        MICROG_RE_PACKAGE_NAME,
        "org.microg.gms",
        "com.mgoogle.android.gms",
    )

    const val REQUEST_DELETE_PACKAGES_PERMISSION = "android.permission.REQUEST_DELETE_PACKAGES"

    // MicroG-RE reads these metadata keys to spoof package identity & signature to GMS endpoints.
    const val META_SPOOFED_PACKAGE_NAME = "app.revanced.android.gms.SPOOFED_PACKAGE_NAME"
    const val META_SPOOFED_PACKAGE_SIGNATURE = "app.revanced.android.gms.SPOOFED_PACKAGE_SIGNATURE"
    const val META_MICROG_PACKAGE_NAME = "app.revanced.MICROG_PACKAGE_NAME"

    const val SPOOFED_YOUTUBE_PACKAGE = "com.google.android.youtube"
    const val SPOOFED_YOUTUBE_SIGNATURE = "24bb24c05e47e0aefa68a58a766179d9b613a600"

    const val EXTENSION_ARCHIVE = "extensions/extension.mpe"
    const val GMS_EXTENSION_CLASS = "Lcom/vishwas09hmh/flow/extension/GmsCoreSupportPatch;"
    const val OAUTH_EXTENSION_CLASS = "Lcom/vishwas09hmh/flow/extension/YouTubeOAuthPatch;"

    val COMPATIBILITY_FLOW = Compatibility(
        name = "Flow",
        packageName = ORIGINAL_PACKAGE_NAME,
        apkFileType = ApkFileType.APK,
        appIconColor = 0x0F0F0F,
        signatures = setOf("4322294ed4caa2d4294140095818080ffe8acc1fbe3cdc76107df45c5286be40"),
        targets = listOf(
            AppTarget(
                version = "3.0.5",
            ),
            AppTarget(
                version = null,
                isExperimental = true,
            ),
        ),
    )
}
