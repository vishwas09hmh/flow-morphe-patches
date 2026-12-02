package com.vishwas09hmh.morphe.flow.gms

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.smali.ExternalLabel
import com.vishwas09hmh.morphe.flow.shared.Constants.COMPATIBILITY_FLOW
import com.vishwas09hmh.morphe.flow.shared.Constants.OAUTH_EXTENSION_CLASS

@Suppress("unused")
val youTubeOAuthPatch = patch(
    name = "MicroG-RE YouTube OAuth",
    description = "Experimental: links a MicroG-RE or Google account via AccountManager and injects Bearer OAuth tokens into login-capable InnerTube requests. Flow's local Room DB has no YouTube cloud sync UI.",
    default = false,
) {
    compatibleWith(COMPATIBILITY_FLOW)
    category("Misc")

    dependsOn(gmsCoreSupportPatch)

    execute {
        // Trigger optional OAuth account prompt / token refresh right after checkGmsCore in MainActivity.onCreate.
        MainActivityOnCreateFingerprint.method.addInstruction(
            1,
            "invoke-static/range { p0 .. p0 }, $OAUTH_EXTENSION_CLASS->promptIfNeeded(Landroid/app/Activity;)V",
        )

        // Capture AccountManager.newChooseAccountIntent result without overriding final ComponentActivity.onActivityResult.
        ComponentActivityOnActivityResultFingerprint.method.apply {
            addInstructionsWithLabels(
                0,
                """
                    invoke-static { p0, p1, p2, p3 }, $OAUTH_EXTENSION_CLASS->handleActivityResult(Landroid/app/Activity;IILandroid/content/Intent;)Z
                    move-result v0
                    if-eqz v0, :not_handled
                    return-void
                """,
                ExternalLabel("not_handled", getInstruction(0)),
            )
        }

        // Inject Authorization: Bearer <token> immediately after HttpRequestKt.headers(...) in InnerTube.ytClient.
        val insertIndex = InnerTubeYtClientFingerprint.instructionMatches[1].index
        InnerTubeYtClientFingerprint.method.addInstructions(
            insertIndex,
            """
                invoke-virtual/range { p2 .. p2 }, Lio/github/aedev/flow/innertube/models/YouTubeClient;->getLoginSupported()Z
                move-result v0
                invoke-static { p1, v0, p3 }, $OAUTH_EXTENSION_CLASS->maybeApplyAuthHeader(Ljava/lang/Object;ZZ)V
            """,
        )
    }
}
