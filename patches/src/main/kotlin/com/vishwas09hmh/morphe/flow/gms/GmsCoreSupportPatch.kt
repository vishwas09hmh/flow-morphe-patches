package com.vishwas09hmh.morphe.flow.gms

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.replaceStrings
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.patch.stringOption
import app.morphe.patcher.string
import com.vishwas09hmh.morphe.flow.shared.Constants.COMPATIBILITY_FLOW
import com.vishwas09hmh.morphe.flow.shared.Constants.DEFAULT_PATCHED_PACKAGE_NAME
import com.vishwas09hmh.morphe.flow.shared.Constants.EXTENSION_ARCHIVE
import com.vishwas09hmh.morphe.flow.shared.Constants.GMS_EXTENSION_CLASS
import com.vishwas09hmh.morphe.flow.shared.Constants.META_MICROG_PACKAGE_NAME
import com.vishwas09hmh.morphe.flow.shared.Constants.META_SPOOFED_PACKAGE_NAME
import com.vishwas09hmh.morphe.flow.shared.Constants.META_SPOOFED_PACKAGE_SIGNATURE
import com.vishwas09hmh.morphe.flow.shared.Constants.MICROG_QUERY_PACKAGES
import com.vishwas09hmh.morphe.flow.shared.Constants.MICROG_RE_PACKAGE_NAME
import com.vishwas09hmh.morphe.flow.shared.Constants.ORIGINAL_PACKAGE_NAME
import com.vishwas09hmh.morphe.flow.shared.Constants.REQUEST_DELETE_PACKAGES_PERMISSION
import com.vishwas09hmh.morphe.flow.shared.Constants.SPOOFED_YOUTUBE_PACKAGE
import com.vishwas09hmh.morphe.flow.shared.Constants.SPOOFED_YOUTUBE_SIGNATURE

private val VALID_PACKAGE_NAME_REGEX =
    Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

@Suppress("unused")
val gmsCoreSupportPatch = patch(
    name = "GmsCore support",
    description = "Integrates MicroG-RE (GmsCore) dependency checks, spoofing metadata, and optional side-by-side package cloning for Flow.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_FLOW)
    category("Misc")

    extendWith(EXTENSION_ARCHIVE)

    val packageNameOption = stringOption(
        key = "packageName",
        default = DEFAULT_PATCHED_PACKAGE_NAME,
        values = mapOf(
            "Default (side-by-side)" to DEFAULT_PATCHED_PACKAGE_NAME,
            "Original (in-place)" to ORIGINAL_PACKAGE_NAME,
        ),
        title = "Package name",
        description = "Package name for the patched Flow APK. Keep default for side-by-side install or use io.github.aedev.flow for in-place install.",
        required = true,
    ) { value ->
        !value.isNullOrBlank() && VALID_PACKAGE_NAME_REGEX.matches(value.trim())
    }

    execute {
        val targetPackageName = packageNameOption.value?.trim()
            ?.takeIf { VALID_PACKAGE_NAME_REGEX.matches(it) }
            ?: throw PatchException("Invalid packageName option: ${packageNameOption.value}")

        patchManifest(targetPackageName)

        // Only Flow's provider authorities & content:// URI prefixes change on package rename;
        // class names, intent actions, and "com.google" strings must stay untouched.
        if (targetPackageName != ORIGINAL_PACKAGE_NAME) {
            replaceStrings(
                string("$ORIGINAL_PACKAGE_NAME.files") to "$targetPackageName.files",
                string("$ORIGINAL_PACKAGE_NAME.auto.artwork") to "$targetPackageName.auto.artwork",
                string("$ORIGINAL_PACKAGE_NAME.androidx-startup") to "$targetPackageName.androidx-startup",
                string("content://$ORIGINAL_PACKAGE_NAME.files", StringComparisonType.STARTS_WITH) to
                    "content://$targetPackageName.files",
                string("content://$ORIGINAL_PACKAGE_NAME.auto.artwork", StringComparisonType.STARTS_WITH) to
                    "content://$targetPackageName.auto.artwork",
            )
        }

        // Application context initialization and startup MicroG-RE verification.
        FlowApplicationOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $GMS_EXTENSION_CLASS->setContext(Landroid/content/Context;)V",
        )
        MainActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $GMS_EXTENSION_CLASS->checkGmsCore(Landroid/app/Activity;)V",
        )
    }
}

private fun patchManifest(targetPackageName: String) {
    resourceXml("AndroidManifest.xml").use { manifest ->
        if (targetPackageName != ORIGINAL_PACKAGE_NAME) {
            manifest.root.setAttribute("package", targetPackageName)

            manifest.elements().forEach { element ->
                val authorities = element.attribute("android:authorities")
                if (authorities != null) {
                    val updatedAuthorities = authorities.split(';').joinToString(";") { segment ->
                        rewritePackagePrefix(segment, ORIGINAL_PACKAGE_NAME, targetPackageName)
                    }
                    if (updatedAuthorities != authorities) {
                        element.setAttribute("android:authorities", updatedAuthorities)
                    }
                }

                if (element.tag == "permission" || element.tag == "uses-permission") {
                    val permName = element.attribute("android:name")
                    if (permName != null && permName.startsWith("$ORIGINAL_PACKAGE_NAME.")) {
                        element.setAttribute(
                            "android:name",
                            rewritePackagePrefix(permName, ORIGINAL_PACKAGE_NAME, targetPackageName),
                        )
                    }
                }
            }
        }

        val queries = manifest.elements("queries").firstOrNull()
            ?: manifest.root.appendChild("queries")
        val existingPackages = queries.children("package")
            .mapNotNull { it.attribute("android:name") }
            .toSet()

        MICROG_QUERY_PACKAGES
            .filterNot { it in existingPackages }
            .forEach { pkg ->
                queries.appendChild("package") {
                    setAttribute("android:name", pkg)
                }
            }

        val hasDeletePerm = manifest.elements("uses-permission")
            .any { it.attribute("android:name") == REQUEST_DELETE_PACKAGES_PERMISSION }
        if (!hasDeletePerm) {
            queries.parent!!.insertChild(queries.index + 1, "uses-permission") {
                setAttribute("android:name", REQUEST_DELETE_PACKAGES_PERMISSION)
            }
        }

        val application = manifest.elements("application").first()
        val metadataEntries = listOf(
            META_SPOOFED_PACKAGE_NAME to SPOOFED_YOUTUBE_PACKAGE,
            META_SPOOFED_PACKAGE_SIGNATURE to SPOOFED_YOUTUBE_SIGNATURE,
            META_MICROG_PACKAGE_NAME to MICROG_RE_PACKAGE_NAME,
        )
        metadataEntries.forEach { (key, value) ->
            val existingMeta = application.children("meta-data")
                .firstOrNull { it.attribute("android:name") == key }
            if (existingMeta != null) {
                existingMeta.setAttribute("android:value", value)
            } else {
                application.appendChild("meta-data") {
                    setAttribute("android:name", key)
                    setAttribute("android:value", value)
                }
            }
        }
    }
}

private fun rewritePackagePrefix(value: String, oldPackage: String, newPackage: String): String =
    when {
        value == oldPackage -> newPackage
        value.startsWith("$oldPackage.") -> newPackage + value.removePrefix(oldPackage)
        else -> value
    }
