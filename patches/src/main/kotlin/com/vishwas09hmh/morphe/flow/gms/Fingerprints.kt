package com.vishwas09hmh.morphe.flow.gms

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.methodCall

internal object FlowApplicationOnCreateFingerprint : Fingerprint(
    definingClass = "Lio/github/aedev/flow/FlowApplication;",
    name = "onCreate",
    returnType = "V",
    parameters = emptyList(),
)

internal object MainActivityOnCreateFingerprint : Fingerprint(
    definingClass = "Lio/github/aedev/flow/MainActivity;",
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

internal object ComponentActivityOnActivityResultFingerprint : Fingerprint(
    definingClass = "Landroidx/activity/ComponentActivity;",
    name = "onActivityResult",
    returnType = "V",
    parameters = listOf("I", "I", "Landroid/content/Intent;"),
)

internal object InnerTubeYtClientFingerprint : Fingerprint(
    definingClass = "Lio/github/aedev/flow/innertube/InnerTube;",
    name = "ytClient",
    returnType = "V",
    parameters = listOf(
        "Lio/ktor/client/request/HttpRequestBuilder;",
        "Lio/github/aedev/flow/innertube/models/YouTubeClient;",
        "Z",
        "Ljava/lang/String;",
    ),
    filters = listOf(
        methodCall(
            definingClass = "Lio/ktor/client/request/HttpRequestKt;",
            name = "headers",
        ),
        methodCall(
            definingClass = "Lio/github/aedev/flow/innertube/models/YouTubeClient;",
            name = "getUserAgent",
            location = MatchAfterImmediately(),
        ),
    ),
)
