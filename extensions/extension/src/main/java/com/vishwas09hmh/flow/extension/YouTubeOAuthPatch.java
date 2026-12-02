package com.vishwas09hmh.flow.extension;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AccountManagerFuture;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Experimental MicroG-RE YouTube OAuth helper for Flow.
 * Lets the user link a MicroG-RE ("app.revanced") or "com.google" account via Android
 * AccountManager and injects "Authorization: Bearer <token>" into login-capable InnerTube
 * requests when setLogin && client.loginSupported are both true.
 */
@SuppressWarnings("unused")
public final class YouTubeOAuthPatch {
    private static final String TAG = "FlowYouTubeOAuth";

    private static final String OAUTH_SCOPE = "oauth2:https://www.googleapis.com/auth/youtube";
    private static final String[] ACCOUNT_TYPES = {"app.revanced", "com.google"};
    private static final int REQUEST_CODE_CHOOSE_ACCOUNT = 0x464C4F57; // 'FLOW'

    private static final String PREFS_NAME = "morphe_flow_oauth";
    private static final String KEY_ACCOUNT_NAME = "account_name";
    private static final String KEY_ACCOUNT_TYPE = "account_type";
    private static final String KEY_SKIPPED = "oauth_skipped";
    private static final String KEY_CACHED_TOKEN = "cached_token";
    private static final String KEY_CACHED_TOKEN_TS = "cached_token_ts";

    private static final long TOKEN_TTL_MS = 45L * 60L * 1000L;
    private static final long PROMPT_DELAY_MS = 450L;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean REFRESHING = new AtomicBoolean(false);

    private static volatile boolean sessionPrompted;
    private static volatile String cachedToken;
    private static volatile long cachedTokenTimestampMs;

    private static volatile Method getHeadersMethod;
    private static volatile Method setHeaderMethod;

    private YouTubeOAuthPatch() {
    }

    /**
     * Injected into MainActivity.onCreate(). Ensures an OAuth account is linked or skipped,
     * and triggers background/interactive token refresh if an account is already configured.
     */
    public static void promptIfNeeded(Activity activity) {
        if (activity == null) {
            return;
        }
        GmsCoreSupportPatch.setContext(activity);
        if (sessionPrompted) {
            return;
        }
        sessionPrompted = true;

        Thread worker = new Thread(() -> {
            try {
                Context ctx = activity.getApplicationContext();
                SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

                String savedName = prefs.getString(KEY_ACCOUNT_NAME, null);
                String savedType = prefs.getString(KEY_ACCOUNT_TYPE, null);

                if (savedName != null && !savedName.isEmpty() && savedType != null && !savedType.isEmpty()) {
                    refreshTokenInteractive(activity, prefs, new Account(savedName, savedType));
                    return;
                }

                if (prefs.getBoolean(KEY_SKIPPED, false)) {
                    return;
                }

                // Wait until MicroG-RE is installed before prompting for YouTube OAuth linking.
                if (!GmsCoreSupportPatch.isOfficialMicroGInstalled(ctx)
                        && !hasAnyGoogleAccount(ctx)) {
                    return;
                }

                MAIN_HANDLER.postDelayed(() -> showAccountLinkDialog(activity, prefs), PROMPT_DELAY_MS);
            } catch (Throwable t) {
                Log.w(TAG, "OAuth prompt check failed", t);
            }
        }, "flow-oauth-init");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * Injected at the start of ComponentActivity.onActivityResult() to capture AccountManager's
     * account chooser result without modifying AndroidX finals.
     */
    public static boolean handleActivityResult(Activity activity, int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_CODE_CHOOSE_ACCOUNT) {
            return false;
        }
        if (activity == null) {
            return true;
        }
        GmsCoreSupportPatch.setContext(activity);

        if (resultCode != Activity.RESULT_OK || data == null) {
            return true;
        }

        String name = data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
        String type = data.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE);
        if (name == null || name.isEmpty() || type == null || type.isEmpty()) {
            return true;
        }

        Context ctx = activity.getApplicationContext();
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putString(KEY_ACCOUNT_NAME, name)
                .putString(KEY_ACCOUNT_TYPE, type)
                .putBoolean(KEY_SKIPPED, false)
                .apply();

        cachedToken = null;
        cachedTokenTimestampMs = 0L;

        Account account = new Account(name, type);
        refreshTokenInteractive(activity, prefs, account);
        Toast.makeText(activity, "Linked MicroG-RE OAuth: " + name, Toast.LENGTH_SHORT).show();
        return true;
    }

    /**
     * Injected into InnerTube.ytClient() after HttpRequestKt.headers(...).
     * Applies Authorization: Bearer <token> only for login-capable calls when linked.
     */
    public static void maybeApplyAuthHeader(Object httpRequestBuilder, boolean loginSupported, boolean setLogin) {
        if (!loginSupported || !setLogin || httpRequestBuilder == null) {
            return;
        }
        try {
            String token = getValidToken();
            if (token == null || token.isEmpty()) {
                return;
            }
            Object headersBuilder = resolveGetHeadersMethod(httpRequestBuilder.getClass())
                    .invoke(httpRequestBuilder);
            if (headersBuilder == null) {
                return;
            }
            resolveSetHeaderMethod(headersBuilder.getClass())
                    .invoke(headersBuilder, "Authorization", "Bearer " + token);
        } catch (Throwable t) {
            Log.w(TAG, "Failed applying OAuth Authorization header", t);
        }
    }

    private static void showAccountLinkDialog(Activity activity, SharedPreferences prefs) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        String message = "Link a MicroG-RE or Google account via AccountManager to attach OAuth "
                + "Bearer tokens to login-capable InnerTube requests?\n\n"
                + "Note: Flow stores subscriptions, watch history, and playlists locally in Room "
                + "and does not sync YouTube account libraries.";

        try {
            new AlertDialog.Builder(activity)
                    .setTitle("MicroG-RE YouTube OAuth")
                    .setMessage(message)
                    .setCancelable(true)
                    .setPositiveButton("Link account", (d, w) -> launchAccountChooser(activity))
                    .setNegativeButton("Later", null)
                    .setNeutralButton("Skip", (d, w) ->
                            prefs.edit().putBoolean(KEY_SKIPPED, true).apply())
                    .show();
        } catch (Throwable t) {
            Log.w(TAG, "Unable to show OAuth link dialog", t);
        }
    }

    private static void launchAccountChooser(Activity activity) {
        try {
            Intent chooser = AccountManager.newChooseAccountIntent(
                    null,
                    null,
                    ACCOUNT_TYPES,
                    "Choose a MicroG-RE or Google account for Flow InnerTube OAuth",
                    OAUTH_SCOPE,
                    null,
                    null);
            activity.startActivityForResult(chooser, REQUEST_CODE_CHOOSE_ACCOUNT);
        } catch (Throwable t) {
            Log.w(TAG, "Failed launching AccountManager chooser", t);
            Toast.makeText(activity, "Unable to open account chooser: " + t.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private static void refreshTokenInteractive(Activity activity, SharedPreferences prefs, Account account) {
        try {
            AccountManager am = AccountManager.get(activity);
            am.getAuthToken(account, OAUTH_SCOPE, null, activity, future -> {
                try {
                    Bundle result = future.getResult();
                    String token = result.getString(AccountManager.KEY_AUTHTOKEN);
                    if (token != null && !token.isEmpty()) {
                        saveToken(prefs, token);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "Interactive OAuth token fetch failed", t);
                }
            }, MAIN_HANDLER);
        } catch (Throwable t) {
            Log.w(TAG, "AccountManager.getAuthToken failed", t);
        }
    }

    private static String getValidToken() {
        long now = System.currentTimeMillis();
        String memToken = cachedToken;
        if (memToken != null && !memToken.isEmpty() && (now - cachedTokenTimestampMs) < TOKEN_TTL_MS) {
            return memToken;
        }

        Context ctx = GmsCoreSupportPatch.getContext();
        if (ctx == null) {
            return null;
        }

        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String name = prefs.getString(KEY_ACCOUNT_NAME, null);
        String type = prefs.getString(KEY_ACCOUNT_TYPE, null);
        if (name == null || name.isEmpty() || type == null || type.isEmpty()) {
            return null;
        }

        String persistedToken = prefs.getString(KEY_CACHED_TOKEN, null);
        long persistedTs = prefs.getLong(KEY_CACHED_TOKEN_TS, 0L);
        if (persistedToken != null && !persistedToken.isEmpty() && (now - persistedTs) < TOKEN_TTL_MS) {
            cachedToken = persistedToken;
            cachedTokenTimestampMs = persistedTs;
            return persistedToken;
        }

        Account account = new Account(name, type);
        if (Looper.myLooper() == Looper.getMainLooper()) {
            refreshTokenBackground(ctx, prefs, account, persistedToken);
            return persistedToken;
        }

        return fetchTokenBlocking(ctx, prefs, account, persistedToken);
    }

    private static void refreshTokenBackground(
            Context ctx,
            SharedPreferences prefs,
            Account account,
            String oldToken) {
        if (!REFRESHING.compareAndSet(false, true)) {
            return;
        }
        Thread worker = new Thread(() -> {
            try {
                fetchTokenBlocking(ctx, prefs, account, oldToken);
            } finally {
                REFRESHING.set(false);
            }
        }, "flow-oauth-refresh");
        worker.setDaemon(true);
        worker.start();
    }

    private static String fetchTokenBlocking(
            Context ctx,
            SharedPreferences prefs,
            Account account,
            String oldToken) {
        try {
            AccountManager am = AccountManager.get(ctx);
            if (oldToken != null && !oldToken.isEmpty()) {
                am.invalidateAuthToken(account.type, oldToken);
            }
            AccountManagerFuture<Bundle> future =
                    am.getAuthToken(account, OAUTH_SCOPE, null, false, null, null);
            Bundle bundle = future.getResult();
            String token = bundle != null ? bundle.getString(AccountManager.KEY_AUTHTOKEN) : null;
            if (token != null && !token.isEmpty()) {
                saveToken(prefs, token);
                return token;
            }
        } catch (Throwable t) {
            Log.w(TAG, "Background OAuth token fetch failed", t);
        }
        return null;
    }

    private static void saveToken(SharedPreferences prefs, String token) {
        long now = System.currentTimeMillis();
        cachedToken = token;
        cachedTokenTimestampMs = now;
        prefs.edit()
                .putString(KEY_CACHED_TOKEN, token)
                .putLong(KEY_CACHED_TOKEN_TS, now)
                .apply();
    }

    private static boolean hasAnyGoogleAccount(Context ctx) {
        AccountManager am = AccountManager.get(ctx);
        for (String accountType : ACCOUNT_TYPES) {
            try {
                if (am.getAccountsByType(accountType).length > 0) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static Method resolveGetHeadersMethod(Class<?> builderClass) throws NoSuchMethodException {
        Method m = getHeadersMethod;
        if (m == null) {
            m = builderClass.getMethod("getHeaders");
            getHeadersMethod = m;
        }
        return m;
    }

    private static Method resolveSetHeaderMethod(Class<?> headersBuilderClass) throws NoSuchMethodException {
        Method m = setHeaderMethod;
        if (m == null) {
            m = headersBuilderClass.getMethod("set", String.class, String.class);
            setHeaderMethod = m;
        }
        return m;
    }
}
