package com.vishwas09hmh.flow.extension;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentProviderClient;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Runtime MicroG-RE (GmsCore) verification and user guidance for Flow.
 * Uses platform AlertDialog prompts so no injected APK string resources are needed.
 */
@SuppressWarnings("unused")
public final class GmsCoreSupportPatch {
    private static final String TAG = "FlowGmsCoreSupport";

    public static final String GMS_CORE_PACKAGE_NAME = "app.revanced.android.gms";
    private static final Uri GMS_CORE_PROVIDER_URI =
            Uri.parse("content://app.revanced.android.gsf.gservices/prefix");
    private static final String MICROG_DOWNLOAD_URL = "https://morphe.software/microg";
    private static final String DONT_KILL_MY_APP_URL = "https://dontkillmyapp.com/?app=MicroG";

    /**
     * Official MicroG-RE release signing certificate SHA-256 digest (lowercase hex).
     */
    private static final String OFFICIAL_MICROG_SIGNING_CERT_SHA256 =
            "0b6c9515afb195fac59601696ba0a7907a0b217ccf720b43148427ccf64343e7";

    private static final String[] CONFLICTING_GMS_PACKAGE_NAMES = {
            "com.mgoogle.android.gms",
            "org.microg.gms",
    };

    private static final String EXTRA_UNINSTALL_ALL_USERS =
            "android.intent.extra.UNINSTALL_ALL_USERS";
    private static final long UNINSTALL_PROMPT_DELAY_MS = 1500L;
    private static final long DIALOG_DELAY_MS = 150L;

    private static final String PREFS_NAME = "morphe_flow_gms";
    private static final String KEY_IGNORED_CONFLICTS = "ignored_conflicts";
    private static final String KEY_IGNORED_MISSING_MICROG = "ignored_missing_microg";
    private static final String KEY_IGNORED_BATTERY = "ignored_battery_warning";

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static volatile Context appContext;
    private static volatile boolean sessionChecked;

    private static final Method CREATE_CONTEXT_AS_USER = resolveCreateContextAsUser();
    private static final Method PACKAGE_MANAGER_GET_PACKAGE_INFO_AS_USER = resolveGetPackageInfoAsUser();
    private static final Method USER_HANDLE_GET_IDENTIFIER = resolveUserHandleGetIdentifier();

    private GmsCoreSupportPatch() {
    }

    /**
     * Stores the application context early from FlowApplication.onCreate().
     */
    public static void setContext(Context context) {
        if (context == null) {
            return;
        }
        Context application = context.getApplicationContext();
        appContext = application != null ? application : context;
    }

    public static Context getContext() {
        return appContext;
    }

    /**
     * Verifies MicroG-RE availability, official signing certificate, conflicting variants,
     * battery optimization exemption, and background provider connectivity.
     */
    public static void checkGmsCore(Activity activity) {
        if (activity == null) {
            return;
        }
        setContext(activity);
        if (sessionChecked) {
            return;
        }
        sessionChecked = true;

        try {
            Context ctx = appContext != null ? appContext : activity.getApplicationContext();
            SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

            List<VariantPackage> variants = findMicroGVariants(ctx);
            List<VariantPackage> conflicts = new ArrayList<>();
            boolean officialInstalled = false;
            int myUserId = currentUserId();

            for (VariantPackage variant : variants) {
                if (variant.officialMicroG) {
                    if (variant.userId == myUserId) {
                        officialInstalled = true;
                    }
                } else {
                    conflicts.add(variant);
                }
            }

            boolean conflictsIgnored = false;
            if (!conflicts.isEmpty()) {
                String signature = conflictSignature(conflicts);
                conflictsIgnored = signature.equals(prefs.getString(KEY_IGNORED_CONFLICTS, ""));
                if (!conflictsIgnored) {
                    showConflictDialog(activity, prefs, conflicts, signature);
                    return;
                }
            }

            if (!officialInstalled && !conflictsIgnored) {
                if (!prefs.getBoolean(KEY_IGNORED_MISSING_MICROG, false)) {
                    showMissingMicroGDialog(activity, prefs);
                }
                return;
            }

            if (officialInstalled && !prefs.getBoolean(KEY_IGNORED_BATTERY, false)) {
                if (!ctx.getPackageManager().hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)
                        && isBatteryOptimized(ctx)) {
                    showBatteryOptimizationDialog(activity, prefs);
                    return;
                }
                checkBackgroundProviderAsync(activity, ctx, prefs);
            }
        } catch (Throwable t) {
            Log.w(TAG, "checkGmsCore failed", t);
        }
    }

    public static boolean isOfficialMicroGInstalled(Context context) {
        if (context == null) {
            return false;
        }
        int myUserId = currentUserId();
        for (VariantPackage variant : findMicroGVariants(context)) {
            if (variant.officialMicroG && variant.userId == myUserId) {
                return true;
            }
        }
        return false;
    }

    private static void checkBackgroundProviderAsync(Activity activity, Context ctx, SharedPreferences prefs) {
        Thread worker = new Thread(() -> {
            try (ContentProviderClient client =
                         ctx.getContentResolver().acquireContentProviderClient(GMS_CORE_PROVIDER_URI)) {
                if (client == null) {
                    showBackgroundRestrictedDialog(activity, prefs);
                }
            } catch (Throwable t) {
                Log.w(TAG, "Failed checking MicroG-RE content provider", t);
            }
        }, "flow-microg-provider-check");
        worker.setDaemon(true);
        worker.start();
    }

    private static void showConflictDialog(
            Activity activity,
            SharedPreferences prefs,
            List<VariantPackage> conflicts,
            String signature) {
        StringBuilder details = new StringBuilder();
        for (VariantPackage variant : conflicts) {
            if (details.length() > 0) {
                details.append('\n');
            }
            details.append("• ").append(variant.packageName);
            if (variant.versionName != null) {
                details.append(" (").append(variant.versionName).append(')');
            }
        }

        String message = "Conflicting or unofficially signed MicroG package(s) detected:\n\n"
                + details
                + "\n\nUninstall conflicting variants and install official MicroG-RE ("
                + GMS_CORE_PACKAGE_NAME + ") for full compatibility.";

        postDialog(activity, () -> new AlertDialog.Builder(activity)
                .setTitle("MicroG-RE conflict")
                .setMessage(message)
                .setCancelable(true)
                .setPositiveButton("Uninstall", (d, w) -> uninstallConflicting(activity, conflicts))
                .setNeutralButton("Ignore", (d, w) ->
                        prefs.edit().putString(KEY_IGNORED_CONFLICTS, signature).apply())
                .show());
    }

    private static void showMissingMicroGDialog(Activity activity, SharedPreferences prefs) {
        String message = "Official MicroG-RE (" + GMS_CORE_PACKAGE_NAME + ") is not installed.\n\n"
                + "Flow works without Google Play Services for anonymous playback, or you can "
                + "install MicroG-RE for Morphe companion compatibility and optional YouTube OAuth.";

        postDialog(activity, () -> new AlertDialog.Builder(activity)
                .setTitle("MicroG-RE not installed")
                .setMessage(message)
                .setCancelable(true)
                .setPositiveButton("Download MicroG-RE", (d, w) -> openUrl(activity, MICROG_DOWNLOAD_URL))
                .setNegativeButton("Later", null)
                .setNeutralButton("Don't ask again", (d, w) ->
                        prefs.edit().putBoolean(KEY_IGNORED_MISSING_MICROG, true).apply())
                .show());
    }

    private static void showBatteryOptimizationDialog(Activity activity, SharedPreferences prefs) {
        String message = "MicroG-RE is subject to Android battery optimization, which can "
                + "interrupt background GmsCore and OAuth token services.\n\n"
                + "Allow unrestricted battery usage for MicroG-RE?";

        postDialog(activity, () -> new AlertDialog.Builder(activity)
                .setTitle("MicroG-RE battery optimization")
                .setMessage(message)
                .setCancelable(true)
                .setPositiveButton("Allow", (d, w) -> openBatteryOptimizationSettings(activity))
                .setNegativeButton("Later", null)
                .setNeutralButton("Ignore", (d, w) ->
                        prefs.edit().putBoolean(KEY_IGNORED_BATTERY, true).apply())
                .show());
    }

    private static void showBackgroundRestrictedDialog(Activity activity, SharedPreferences prefs) {
        String message = "MicroG-RE (" + GMS_CORE_PACKAGE_NAME + ") is installed, but its "
                + "gservices provider is not reachable in the background.\n\n"
                + "Disable OEM background restrictions for MicroG-RE if OAuth or GmsCore checks fail.";

        postDialog(activity, () -> new AlertDialog.Builder(activity)
                .setTitle("MicroG-RE background access")
                .setMessage(message)
                .setCancelable(true)
                .setPositiveButton("Open guide", (d, w) -> openUrl(activity, DONT_KILL_MY_APP_URL))
                .setNegativeButton("Later", null)
                .setNeutralButton("Ignore", (d, w) ->
                        prefs.edit().putBoolean(KEY_IGNORED_BATTERY, true).apply())
                .show());
    }

    private static void postDialog(Activity activity, Runnable showAction) {
        MAIN_HANDLER.postDelayed(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            try {
                showAction.run();
            } catch (Throwable t) {
                Log.w(TAG, "Unable to show MicroG-RE dialog", t);
            }
        }, DIALOG_DELAY_MS);
    }

    @SuppressLint("BatteryLife")
    private static void openBatteryOptimizationSettings(Activity activity) {
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.fromParts("package", GMS_CORE_PACKAGE_NAME, null));
            activity.startActivity(intent);
        } catch (Throwable t) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable inner) {
                Toast.makeText(activity, "Open Settings to disable battery optimization for MicroG-RE",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private static void openUrl(Activity activity, String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(activity, "Unable to open " + url, Toast.LENGTH_LONG).show();
        }
    }

    private static boolean isBatteryOptimized(Context context) {
        PowerManager powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return powerManager != null && !powerManager.isIgnoringBatteryOptimizations(GMS_CORE_PACKAGE_NAME);
    }

    private static void uninstallConflicting(Activity activity, List<VariantPackage> conflicts) {
        List<String> uniquePackages = new ArrayList<>();
        for (VariantPackage variant : conflicts) {
            if (!uniquePackages.contains(variant.packageName)) {
                uniquePackages.add(variant.packageName);
            }
        }
        for (int i = 0; i < uniquePackages.size(); i++) {
            String pkg = uniquePackages.get(i);
            MAIN_HANDLER.postDelayed(() -> uninstallForAllUsers(activity, pkg), UNINSTALL_PROMPT_DELAY_MS * i);
        }
    }

    @SuppressWarnings("deprecation")
    private static void uninstallForAllUsers(Context context, String packageName) {
        try {
            Intent intent = new Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:" + packageName));
            intent.putExtra(EXTRA_UNINSTALL_ALL_USERS, true);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Throwable t) {
            Log.w(TAG, "Failed uninstall request for " + packageName, t);
        }
    }

    private static List<VariantPackage> findMicroGVariants(Context context) {
        List<VariantPackage> variants = new ArrayList<>();
        int myUserId = currentUserId();
        scanUser(context, myUserId, null, variants);

        try {
            UserManager userManager = (UserManager) context.getSystemService(Context.USER_SERVICE);
            if (userManager != null) {
                for (UserHandle handle : userManager.getUserProfiles()) {
                    int userId = userHandleIdentifier(handle);
                    if (userId >= 0 && userId != myUserId) {
                        scanUser(context, userId, handle, variants);
                    }
                }
            }
        } catch (Throwable t) {
            Log.d(TAG, "Unable to enumerate user profiles", t);
        }

        return variants;
    }

    private static void scanUser(
            Context context,
            int userId,
            UserHandle handle,
            List<VariantPackage> out) {
        List<String> candidates = new ArrayList<>();
        candidates.add(GMS_CORE_PACKAGE_NAME);
        Collections.addAll(candidates, CONFLICTING_GMS_PACKAGE_NAMES);

        for (String pkg : candidates) {
            PackageInfo info = getPackageInfoForUser(context, pkg, userId, handle);
            if (info == null) {
                continue;
            }
            boolean official = GMS_CORE_PACKAGE_NAME.equals(pkg) && matchesSigningCert(info);
            out.add(new VariantPackage(pkg, userId, info.versionName, official));
        }
    }

    private static int currentUserId() {
        return Process.myUid() / 100000;
    }

    private static PackageInfo getPackageInfoForUser(
            Context context,
            String packageName,
            int userId,
            UserHandle handle) {
        if (userId == currentUserId()) {
            try {
                return context.getPackageManager().getPackageInfo(packageName, signatureFlags());
            } catch (PackageManager.NameNotFoundException e) {
                return null;
            }
        }

        if (handle != null && CREATE_CONTEXT_AS_USER != null) {
            try {
                Context userContext = (Context) CREATE_CONTEXT_AS_USER.invoke(context, handle, 0);
                if (userContext != null) {
                    return userContext.getPackageManager().getPackageInfo(packageName, signatureFlags());
                }
            } catch (PackageManager.NameNotFoundException e) {
                return null;
            } catch (InvocationTargetException | IllegalAccessException e) {
                if (e.getCause() instanceof PackageManager.NameNotFoundException) {
                    return null;
                }
            }
        }

        if (PACKAGE_MANAGER_GET_PACKAGE_INFO_AS_USER == null) {
            return null;
        }
        try {
            return (PackageInfo) PACKAGE_MANAGER_GET_PACKAGE_INFO_AS_USER.invoke(
                    context.getPackageManager(), packageName, signatureFlags(), userId);
        } catch (InvocationTargetException | IllegalAccessException e) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static int signatureFlags() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
    }

    @SuppressWarnings("deprecation")
    private static boolean matchesSigningCert(PackageInfo info) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                if (info.signingInfo == null) {
                    return false;
                }
                if (matchesAnySignature(info.signingInfo.getApkContentsSigners())) {
                    return true;
                }
                return matchesAnySignature(info.signingInfo.getSigningCertificateHistory());
            }
            return matchesAnySignature(info.signatures);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean matchesAnySignature(Signature[] signatures) {
        if (signatures == null) {
            return false;
        }
        for (Signature signature : signatures) {
            String hex = sha256Hex(signature.toByteArray());
            if (OFFICIAL_MICROG_SIGNING_CERT_SHA256.equalsIgnoreCase(hex)) {
                return true;
            }
        }
        return false;
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String conflictSignature(List<VariantPackage> conflicts) {
        List<String> entries = new ArrayList<>(conflicts.size());
        for (VariantPackage variant : conflicts) {
            entries.add(variant.packageName + "@" + variant.userId + "@" + variant.versionName);
        }
        Collections.sort(entries);
        StringBuilder sb = new StringBuilder();
        for (String entry : entries) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(entry);
        }
        return sb.toString();
    }

    private static int userHandleIdentifier(UserHandle handle) {
        try {
            if (USER_HANDLE_GET_IDENTIFIER == null) {
                return -1;
            }
            Object value = USER_HANDLE_GET_IDENTIFIER.invoke(handle);
            return value instanceof Integer ? (Integer) value : -1;
        } catch (InvocationTargetException | IllegalAccessException e) {
            return -1;
        }
    }

    @SuppressWarnings("JavaReflectionMemberAccess")
    private static Method resolveCreateContextAsUser() {
        try {
            return Context.class.getMethod("createContextAsUser", UserHandle.class, int.class);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    @SuppressWarnings("JavaReflectionMemberAccess")
    private static Method resolveGetPackageInfoAsUser() {
        try {
            return PackageManager.class.getMethod("getPackageInfoAsUser", String.class, int.class, int.class);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    @SuppressWarnings("JavaReflectionMemberAccess")
    private static Method resolveUserHandleGetIdentifier() {
        try {
            return UserHandle.class.getMethod("getIdentifier");
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private static final class VariantPackage {
        final String packageName;
        final int userId;
        final String versionName;
        final boolean officialMicroG;

        VariantPackage(String packageName, int userId, String versionName, boolean officialMicroG) {
            this.packageName = packageName;
            this.userId = userId;
            this.versionName = versionName;
            this.officialMicroG = officialMicroG;
        }
    }
}
