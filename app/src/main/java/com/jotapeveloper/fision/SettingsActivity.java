package com.jotapeveloper.fision;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.imageview.ShapeableImageView;
import com.jotapeveloper.fision.cloud.ApiClient;
import com.jotapeveloper.fision.cloud.AuthManager;
import com.jotapeveloper.fision.cloud.AvatarManager;
import com.jotapeveloper.fision.cloud.CloudRepository;
import com.jotapeveloper.fision.cloud.FisionApi;
import com.jotapeveloper.fision.cloud.ServerInfoManager;
import com.jotapeveloper.fision.cloud.ServerPrefs;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/** Redesigned settings screen with a card-based layout. Every option is
 *  a tappable card that opens the relevant dialog or triggers the action. */
public class SettingsActivity extends AppCompatActivity
        implements SettingsAdapter.OnItemClickListener {

    // Card ids used by the adapter to dispatch clicks
    private static final String ID_ACCOUNT   = "account";
    private static final String ID_DESIGN    = "design";
    private static final String ID_PERFORMANCE = "performance";
    private static final String ID_LANGUAGE  = "language";
    private static final String ID_GPU       = "gpu";

    /** Boolean extra: open the GPU card dialog right after launch. */
    public static final String EXTRA_OPEN_GPU = "open_gpu";
    private static final String ID_VERSION   = "server_version";
    private static final String ID_TEST      = "server_test";
    private static final String ID_ABOUT     = "about";
    private static final String ID_DEBUG_ONBOARDING = "debug_onboarding";
    private static final String ID_LOGOUT    = "logout";
    private static final String ID_GITHUB    = "github";
    private static final String GITHUB_URL   = "https://github.com/jotapemj/Fision-AppAndroid";
    private static final String ID_DONATE    = "donate";
    private static final String DONATION_URL =
            "https://www.paypal.com/donate/?hosted_button_id=7XGEUCU59RRE4";

    private RecyclerView rv;
    private SettingsAdapter adapter;
    private final List<SettingsItem> items = new ArrayList<>();

    private ActivityResultLauncher<String> avatarPicker;
    private final ServerInfoManager.Listener serverInfoListener = this::rebuildItems;
    private final AvatarManager.Listener avatarListener = user -> rebuildItems();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.jotapeveloper.fision.design.AccentColorManager.get(this).applyOverlayTo(this);
        setContentView(R.layout.settings_activity);

        // Gallery path of the avatar studio: picker, then crop; cancelling either
        // or finishing the crop returns to the account dialog.
        ActivityResultLauncher<Intent> avatarCrop = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), r -> showAccountDialog());
        avatarPicker = registerForActivityResult(
                new ActivityResultContracts.GetContent(), uri -> {
                    if (uri == null) { showAccountDialog(); return; }
                    Intent i = new Intent(this, CropAvatarActivity.class);
                    i.putExtra(CropAvatarActivity.EXTRA_SOURCE_URI, uri);
                    avatarCrop.launch(i);
                });

        rv = findViewById(R.id.rv_settings);
        rv.setLayoutManager(new LinearLayoutManager(this));
        adapter = new SettingsAdapter(items, this);
        rv.setAdapter(adapter);

        rebuildItems();

        // Opened from the low-VRAM chip in the main toolbar: show the GPU card.
        if (savedInstanceState == null && getIntent().getBooleanExtra(EXTRA_OPEN_GPU, false)) {
            rv.post(this::showGpuDialog);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ServerInfoManager.get(this).addListener(serverInfoListener);
        AvatarManager.get(this).addListener(avatarListener);
        // Poll the server for fresh info every time Settings opens so a
        // version bump on the server side is reflected without needing a
        // logout / login cycle. The listener repaints when the fetch lands.
        if (AuthManager.get(this).isLoggedIn()) {
            ServerInfoManager.get(this).refresh();
        }
        rebuildItems();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ServerInfoManager.get(this).removeListener(serverInfoListener);
        AvatarManager.get(this).removeListener(avatarListener);
    }

    // ---------------- build item list from current state ----------------
    private void rebuildItems() {
        items.clear();
        AuthManager auth = AuthManager.get(this);
        ServerPrefs sp = ServerPrefs.get(this);

        // Header card: user info if logged in, "local mode" otherwise
        String user  = auth.isLoggedIn() ? sp.getUsername() : "";
        String email = auth.isLoggedIn() ? sp.getUrl() : "";
        items.add(SettingsItem.header(ID_ACCOUNT, user, email));

        // Section: Server, only with a session (no server to ask otherwise;
        // the account header above is the way to sign in).
        if (auth.isLoggedIn()) addServerSection(auth);

        // Section: App
        addAppAndAboutSections(auth);
        adapter.notifyDataSetChanged();
    }

    private void addServerSection(AuthManager auth) {
        items.add(SettingsItem.section("sec_server",
                getString(R.string.settings_section_server)));
        SettingsItem gpuCard = SettingsItem.card(ID_GPU, R.drawable.ic_gpu,
                getString(R.string.server_gpu_title),
                gpuSubtitle());
        // Less free VRAM than the server's minimum: subtitle in warning orange.
        if (auth.isLoggedIn() && ServerInfoManager.get(this).isVramLow()) {
            gpuCard.subtitleColorOverride = R.color.gpu_warning_accent;
        }
        items.add(gpuCard);
        // Server version card. Hidden when there is no session (no server to
        // ask) or when the server did not report a version (pre-1.1.0). The
        // card is read-only: no chevron and no click handler in the dispatch.
        String serverVersion = ServerInfoManager.get(this).getVersion();
        if (auth.isLoggedIn() && serverVersion != null) {
            boolean incompatible = ServerInfoManager.get(this).isIncompatible();
            String ver = getString(R.string.server_version_fmt, serverVersion);
            CharSequence sub = ver;
            if (incompatible) {
                // "Server: v1.x" (version in warning orange) / "Compatible: v2.x–3.x".
                String compat = getString(R.string.server_version_fmt,
                        ServerInfoManager.supportedRangeLabel());
                String text = getString(R.string.server_version_incompatible, ver, compat);
                android.text.SpannableString sp = new android.text.SpannableString(text);
                int at = text.indexOf(ver);
                if (at >= 0) {
                    sp.setSpan(new android.text.style.ForegroundColorSpan(
                                    ContextCompat.getColor(this, R.color.gpu_warning_accent)),
                            at, at + ver.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sp.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                            at, at + ver.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                int c = text.indexOf(compat, at + ver.length());
                if (c >= 0) sp.setSpan(new android.text.style.ForegroundColorSpan(0xFFF0F0F0),
                        c, c + compat.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sub = sp;
            }
            SettingsItem versionCard = SettingsItem.card(ID_VERSION,
                    incompatible ? R.drawable.ic_warning : R.drawable.ic_info,
                    getString(R.string.server_version_title), sub);
            versionCard.showChevron = false;
            // Other API generation: warning icon in orange.
            if (incompatible) versionCard.iconTintOverride = R.color.gpu_warning_accent;
            items.add(versionCard);
        }
        items.add(SettingsItem.card(ID_TEST, R.drawable.ic_signal,
                getString(R.string.server_test_title),
                null));
    }

    private void addAppAndAboutSections(AuthManager auth) {
        items.add(SettingsItem.section("sec_app",
                getString(R.string.settings_section_app)));
        items.add(SettingsItem.card(ID_DESIGN, R.drawable.ic_design,
                getString(R.string.design_title),
                getString(R.string.design_summary)));
        items.add(SettingsItem.card(ID_PERFORMANCE, R.drawable.ic_speedometer,
                getString(R.string.performance_title),
                null));
        items.add(SettingsItem.card(ID_LANGUAGE, R.drawable.ic_language,
                getString(R.string.settings_language_title),
                currentLanguageLabel()));

        // Section: About
        items.add(SettingsItem.section("sec_about",
                getString(R.string.settings_section_about)));
        items.add(SettingsItem.card(ID_ABOUT, R.drawable.ic_info,
                getString(R.string.about_title),
                null));

        SettingsItem github = SettingsItem.card(ID_GITHUB, R.drawable.ic_github,
                getString(R.string.settings_github_title),
                null);
        github.externalLink = true;
        items.add(github);

        SettingsItem donate = SettingsItem.card(ID_DONATE, R.drawable.ic_volunteer_activism,
                getString(R.string.settings_donate_title),
                null);
        donate.externalLink = true;
        items.add(donate);

        // Optional sign-out card only when there is an active session
        if (auth.isLoggedIn()) {
            SettingsItem logout = SettingsItem.card(ID_LOGOUT, R.drawable.ic_logout,
                    getString(R.string.settings_logout_title),
                    null);
            logout.iconTintOverride = R.color.cloud_offline;
            items.add(logout);
        }

        // Debug builds: welcome and tours always, or as in release. Not translated (debug tool).
        if (com.jotapeveloper.fision.onboarding.Onboarding.isDebugBuild(this)) {
            items.add(SettingsItem.section("sec_debug", "Debug"));
            boolean always = com.jotapeveloper.fision.onboarding.Onboarding.debugAlwaysShow(this);
            items.add(SettingsItem.card(ID_DEBUG_ONBOARDING, R.drawable.ic_tour,
                    "Welcome and tours",
                    always ? "Always shown (tap for release behaviour)"
                           : "Release behaviour (tap to always show)"));
        }
    }

    /** Library and player tours show again; back to the library, where the first one starts. */
    private void replayTours() {
        com.jotapeveloper.fision.onboarding.Onboarding.resetAll(this);
        android.widget.Toast.makeText(this, R.string.settings_tour_reset,
                android.widget.Toast.LENGTH_SHORT).show();
        finish();
    }

    private CharSequence gpuSubtitle() {
        AuthManager auth = AuthManager.get(this);
        ServerInfoManager mgr = ServerInfoManager.get(this);
        if (!auth.isLoggedIn() || !mgr.isLoaded()) {
            return getString(R.string.server_gpu_unknown);
        }
        if (mgr.hasGpu()) {
            String name = mgr.getGpuName();
            if (name == null || name.isEmpty()) name = getString(R.string.server_gpu_ok_short);
            String free = vramFreeText(mgr);
            if (free != null) return name + " · " + free;
            return getString(R.string.server_gpu_ok_fmt, name, Math.max(0, mgr.getVramMb() / 1024));
        }
        return getString(R.string.server_gpu_missing);
    }

    /** "22.1 / 24 GB free" from the last fetch, or null when the server does
     *  not report the free memory (before 1.4.0). */
    @androidx.annotation.Nullable
    private String vramFreeText(ServerInfoManager mgr) {
        int freeMb = mgr.getVramFreeMb();
        if (freeMb < 0) return null;
        return getString(R.string.vram_free_of_total_fmt, freeMb / 1024f,
                Math.max(0, mgr.getVramMb() / 1024));
    }

    private CharSequence currentLanguageLabel() {
        return getResources().getStringArray(R.array.lang_entries)[AppLanguage.currentIndex()];
    }

    // ---------------- click dispatch ----------------
    @Override
    public void onSettingsItemClick(SettingsItem item) {
        switch (item.id) {
            case ID_ACCOUNT:      onAccountClicked();     break;
            case ID_DESIGN:       showDesignDialog();     break;
            case ID_PERFORMANCE:  showPerformanceDialog(); break;
            case ID_LANGUAGE:     onLanguageClicked();    break;
            case ID_GPU:      onGpuClicked();      break;
            case ID_TEST:     runConnectionTest(); break;
            case ID_ABOUT:    showAboutDialog();   break;
            case ID_DEBUG_ONBOARDING:
                com.jotapeveloper.fision.onboarding.Onboarding.setDebugAlwaysShow(this,
                        !com.jotapeveloper.fision.onboarding.Onboarding.debugAlwaysShow(this));
                rebuildItems();
                break;
            case ID_LOGOUT:   onLogoutClicked();   break;
            case ID_GITHUB:   openUrl(GITHUB_URL);   break;
            case ID_DONATE:   openUrl(DONATION_URL); break;
        }
    }

    private void openUrl(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, R.string.login_err_server, Toast.LENGTH_SHORT).show();
        }
    }

    private void onAccountClicked() {
        if (AuthManager.get(this).isLoggedIn()) {
            showAccountDialog();
        } else {
            LoginDialog.show(this, true, new LoginDialog.Callback() {
                @Override public void onLoggedIn(String u) { rebuildItems(); }
                @Override public void onLocalMode()        { rebuildItems(); }
            });
        }
    }

    private void onGpuClicked() {
        showGpuDialog();
    }

    private void showGpuDialog() {
        View v = getLayoutInflater().inflate(R.layout.gpu_status_dialog, null);
        View badgeWrap    = v.findViewById(R.id.fl_gpu_dialogBadge);
        ImageView ivBadge = v.findViewById(R.id.iv_gpu_dialogBadge);
        TextView tvState  = v.findViewById(R.id.tv_gpu_dialogState);
        TextView tvName   = v.findViewById(R.id.tv_gpu_dialogName);
        TextView tvVram   = v.findViewById(R.id.tv_gpu_dialogVram);
        TextView tvVramWarning = v.findViewById(R.id.tv_gpu_dialogVramWarning);
        TextView tvDriver = v.findViewById(R.id.tv_gpu_dialogDriver);
        View detailsWrap  = v.findViewById(R.id.ll_gpu_dialogDetailsWrap);
        MaterialButton bRefresh = v.findViewById(R.id.b_gpu_dialogRefresh);
        MaterialButton bClose   = v.findViewById(R.id.b_gpu_dialogClose);

        AlertDialog dlg = new AlertDialog.Builder(this, R.style.Theme_Fision_BlurDialog)
                .setView(v)
                .setCancelable(true)
                .create();
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));

        // Paint the dialog against the current cache state
        Runnable paint = () -> paintGpuDialog(badgeWrap, ivBadge, tvState, tvName, tvVram,
                tvVramWarning, tvDriver, detailsWrap, bRefresh);
        paint.run();

        // Live-refresh: repaint on every ServerInfoManager notification
        ServerInfoManager.Listener liveListener = paint::run;
        ServerInfoManager.get(this).addListener(liveListener);

        applyActivityBlur();
        dlg.setOnDismissListener(d -> {
            ServerInfoManager.get(this).removeListener(liveListener);
            removeActivityBlur();
        });

        bRefresh.setOnClickListener(x -> {
            if (!AuthManager.get(this).isLoggedIn()) {
                dlg.dismiss();
                onAccountClicked();
                return;
            }
            bRefresh.setEnabled(false);
            ServerInfoManager.get(this).refresh(() -> {
                bRefresh.setEnabled(true);
                paint.run();
                rebuildItems();
            });
        });
        bClose.setOnClickListener(x -> dlg.dismiss());
        dlg.show();
    }

    private void paintGpuDialog(View badgeWrap, ImageView ivBadge, TextView tvState,
                                 TextView tvName, TextView tvVram, TextView tvVramWarning,
                                 TextView tvDriver, View detailsWrap,
                                 MaterialButton bRefresh) {
        AuthManager auth = AuthManager.get(this);
        ServerInfoManager mgr = ServerInfoManager.get(this);

        if (!auth.isLoggedIn() || !mgr.isLoaded()) {
            badgeWrap.setBackgroundResource(R.drawable.gpu_cross_badge_bg);
            badgeWrap.getBackground().setTint(
                    ContextCompat.getColor(this, R.color.AppDarkGrey));
            ivBadge.setImageResource(R.drawable.ic_cross_thin);
            tvState.setText(R.string.gpu_dialog_title_unknown);
            tvName.setText(R.string.gpu_dialog_no_data);
            detailsWrap.setVisibility(View.GONE);
            return;
        }
        if (mgr.hasGpu()) {
            badgeWrap.setBackgroundResource(R.drawable.gpu_check_badge_bg);
            ivBadge.setImageResource(R.drawable.ic_check_thin);
            tvState.setText(R.string.gpu_dialog_title_ok);
            String name = mgr.getGpuName();
            if (name == null || name.isEmpty()) name = getString(R.string.server_gpu_ok_short);
            tvName.setText(name);
            String free = vramFreeText(mgr);
            tvVram.setText(free != null ? free
                    : getString(R.string.vram_gb_fmt, Math.max(0, mgr.getVramMb() / 1024)));
            // Orange plus a note when the free VRAM is under the server's minimum.
            boolean low = mgr.isVramLow();
            if (low) {
                tvVram.setTextColor(ContextCompat.getColor(this, R.color.gpu_warning_accent));
            } else {
                tvVram.setTextColor(tvDriver.getTextColors());
            }
            tvVramWarning.setVisibility(low ? View.VISIBLE : View.GONE);
            String driver = mgr.getDriver();
            tvDriver.setText(driver == null || driver.isEmpty() ? "—" : driver);
            detailsWrap.setVisibility(View.VISIBLE);
        } else {
            badgeWrap.setBackgroundResource(R.drawable.gpu_cross_badge_bg);
            ivBadge.setImageResource(R.drawable.ic_cross_thin);
            tvState.setText(R.string.gpu_dialog_title_missing);
            tvName.setText(R.string.gpu_dialog_no_gpu_body);
            detailsWrap.setVisibility(View.GONE);
        }
    }

    private void onLogoutClicked() {
        BlurDialogs.confirm(this, R.drawable.ic_logout,
                getString(R.string.settings_logout_confirm),
                getString(R.string.settings_logout_title), getString(R.string.NO), () -> {
                    AuthManager.get(this).logout();
                    rebuildItems();
                });
    }

    private void showPerformanceDialog() {
        String[] entries = new String[] {
                getString(R.string.performance_audio3d_scene),
                getString(R.string.performance_audio3d_flat)
        };
        boolean sceneCurrent = com.jotapeveloper.fision.audio3d.PerformancePrefs
                .isAudio3DSceneEnabled(this);
        int checked = sceneCurrent ? 0 : 1;

        View dialogView = LayoutInflater.from(this).inflate(R.layout.single_choice_dialog, null);
        TextView tvTitle = dialogView.findViewById(R.id.tv_singleChoiceTitle);
        LinearLayout opts = dialogView.findViewById(R.id.ll_singleChoiceOptions);
        MaterialButton bCancel = dialogView.findViewById(R.id.b_singleChoiceCancel);
        tvTitle.setText(R.string.performance_title);

        // Section of the options below (more sections can follow later).
        TextView section = new TextView(this);
        section.setText(R.string.audio3d_title);
        section.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
        section.setTypeface(
                androidx.core.content.res.ResourcesCompat.getFont(this, R.font.noto_sans_regular),
                android.graphics.Typeface.BOLD);
        section.setTextColor(0xFF9A9A9A);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.bottomMargin = (int) (8f * getResources().getDisplayMetrics().density);
        slp.setMarginStart((int) (4f * getResources().getDisplayMetrics().density));
        section.setLayoutParams(slp);
        opts.addView(section);

        AlertDialog dlg = new AlertDialog.Builder(this, R.style.Theme_Fision_BlurDialog)
                .setView(dialogView)
                .setCancelable(true)
                .create();
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));

        int primary = com.jotapeveloper.fision.design.AccentColorManager.resolveAccent(this);
        int white   = ContextCompat.getColor(this, R.color.AppWhite);
        float density = getResources().getDisplayMetrics().density;
        int padH  = (int) (14f * density);
        int padV  = (int) (12f * density);
        int gapPx = (int) (8f  * density);

        for (int i = 0; i < entries.length; i++) {
            final int idx = i;
            TextView row = new TextView(this);
            row.setText(entries[i]);
            row.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
            row.setTypeface(
                    androidx.core.content.res.ResourcesCompat.getFont(this, R.font.noto_sans_regular),
                    idx == checked ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            row.setTextColor(idx == checked ? primary : white);
            row.setBackgroundResource(idx == checked
                    ? R.drawable.dialog_option_active
                    : R.drawable.dialog_option_inactive);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                row.setForeground(ContextCompat.getDrawable(this, R.drawable.settings_card_ripple));
            }
            row.setPadding(padH, padV, padH, padV);
            row.setClickable(true);
            row.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = gapPx;
            row.setLayoutParams(lp);
            row.setOnClickListener(v -> {
                dlg.dismiss();
                boolean pickScene = (idx == 0);
                com.jotapeveloper.fision.audio3d.PerformancePrefs
                        .setAudio3DSceneEnabled(this, pickScene);
                rebuildItems();
            });
            opts.addView(row);
        }

        applyActivityBlur();
        dlg.setOnDismissListener(d -> removeActivityBlur());
        bCancel.setOnClickListener(v -> dlg.dismiss());
        dlg.show();
    }

    private void onLanguageClicked() {
        String[] entries = getResources().getStringArray(R.array.lang_entries);
        int checked = AppLanguage.currentIndex();

        // Same look and feel as every other single-choice dialog in the app
        // (single_choice_dialog + chip rows + activity blur).
        View dialogView = LayoutInflater.from(this).inflate(R.layout.single_choice_dialog, null);
        TextView tvTitle = dialogView.findViewById(R.id.tv_singleChoiceTitle);
        LinearLayout opts = dialogView.findViewById(R.id.ll_singleChoiceOptions);
        MaterialButton bCancel = dialogView.findViewById(R.id.b_singleChoiceCancel);
        tvTitle.setText(R.string.settings_language_dialog_title);

        AlertDialog dlg = new AlertDialog.Builder(this, R.style.Theme_Fision_BlurDialog)
                .setView(dialogView)
                .setCancelable(true)
                .create();
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));

        int primary = com.jotapeveloper.fision.design.AccentColorManager.resolveAccent(this);
        int white   = ContextCompat.getColor(this, R.color.AppWhite);
        float density = getResources().getDisplayMetrics().density;
        int padH  = (int) (14f * density);
        int padV  = (int) (12f * density);
        int gapPx = (int) (8f  * density);

        for (int i = 0; i < entries.length; i++) {
            final int idx = i;
            TextView row = new TextView(this);
            row.setText(entries[i]);
            row.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
            row.setTypeface(
                    androidx.core.content.res.ResourcesCompat.getFont(this, R.font.noto_sans_regular),
                    idx == checked ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            row.setTextColor(idx == checked ? primary : white);
            row.setBackgroundResource(idx == checked
                    ? R.drawable.dialog_option_active
                    : R.drawable.dialog_option_inactive);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                row.setForeground(ContextCompat.getDrawable(this, R.drawable.settings_card_ripple));
            }
            row.setPadding(padH, padV, padH, padV);
            row.setClickable(true);
            row.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = gapPx;
            row.setLayoutParams(lp);
            row.setOnClickListener(v -> {
                dlg.dismiss();
                // AppCompat recreates the open activities in the new language.
                if (idx != checked) AppLanguage.set(AppLanguage.TAGS[idx]);
            });
            opts.addView(row);
        }

        applyActivityBlur();
        dlg.setOnDismissListener(d -> removeActivityBlur());
        bCancel.setOnClickListener(v -> dlg.dismiss());
        dlg.show();
    }

    // ---------------- account dialog ----------------
    private void showAccountDialog() {
        View v = getLayoutInflater().inflate(R.layout.account_dialog, null);
        TextView tvInitial = v.findViewById(R.id.tv_accountInitial);
        TextView tvUser    = v.findViewById(R.id.tv_accountUser);
        TextView tvServer  = v.findViewById(R.id.tv_accountServer);
        ShapeableImageView ivAvatar = v.findViewById(R.id.iv_accountAvatar);
        View avatarWrap = v.findViewById(R.id.fl_accountAvatarWrap);
        View badge = v.findViewById(R.id.iv_accountEditBadge);
        MaterialButton bChange = v.findViewById(R.id.b_accountChangePassword);

        ServerPrefs sp = ServerPrefs.get(this);
        String user = sp.getUsername();
        tvInitial.setText(user.isEmpty() ? "?" : user.substring(0, 1).toUpperCase(Locale.ROOT));
        tvUser.setText(user);
        tvServer.setText(serverPillText(sp.getUrl()));
        paintAvatarInto(user, tvInitial, ivAvatar);

        AlertDialog dlg = new AlertDialog.Builder(this, R.style.Theme_Fision_BlurDialog)
                .setView(v)
                .setCancelable(true)
                .create();
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        applyActivityBlur();
        AvatarManager.Listener live = uname ->
                paintAvatarInto(sp.getUsername(), tvInitial, ivAvatar);
        AvatarManager.get(this).addListener(live);
        dlg.setOnDismissListener(d -> {
            AvatarManager.get(this).removeListener(live);
            removeActivityBlur();
        });

        // With a photo: Change / Remove menu on the badge. Without one: straight
        // to the avatar studio (its "Pick from device" falls back to the gallery).
        avatarWrap.setOnClickListener(x -> {
            if (AvatarManager.get(this).hasLocalAvatar(user)) {
                showAvatarMenu(badge, dlg, user, tvInitial, ivAvatar);
            } else {
                dlg.dismiss();
                openAvatarStudio();
            }
        });
        bChange.setOnClickListener(x -> {
            dlg.dismiss();
            ChangePasswordDialog.show(this, new ChangePasswordDialog.Callback() {});
        });
        dlg.show();
    }

    /** "host:port · v2.0.0": URL without scheme nor trailing slash, plus the
     *  server version when known. */
    private String serverPillText(String url) {
        String host = url == null ? "" : url.trim()
                .replaceFirst("(?i)^https?://", "").replaceAll("/+$", "");
        String ver = ServerInfoManager.get(this).getVersion();
        return ver == null ? host : host + " · " + getString(R.string.server_version_fmt, ver);
    }

    /** Change / Remove photo popup anchored to the edit badge. */
    private void showAvatarMenu(View anchor, AlertDialog dlg, String user,
                                TextView tvInitial, ShapeableImageView ivAvatar) {
        View menu = LayoutInflater.from(this).inflate(R.layout.avatar_context_menu, null);
        android.widget.PopupWindow popup = new android.widget.PopupWindow(menu,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                /*focusable=*/ true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(8f * getResources().getDisplayMetrics().density);
        popup.setOutsideTouchable(true);
        menu.findViewById(R.id.tv_avatarMenuChange).setOnClickListener(x -> {
            popup.dismiss();
            dlg.dismiss();
            openAvatarStudio();
        });
        menu.findViewById(R.id.tv_avatarMenuRemove).setOnClickListener(x -> {
            popup.dismiss();
            AvatarManager.get(this).deleteAvatar(user, new AvatarManager.UploadCallback() {
                @Override public void onSuccess() {
                    paintAvatarInto(user, tvInitial, ivAvatar);
                    rebuildItems();
                }
                @Override public void onFailure(int code, String reason) {
                    Toast.makeText(SettingsActivity.this,
                            R.string.login_err_server, Toast.LENGTH_LONG).show();
                }
            });
        });
        popup.showAsDropDown(anchor, 0, 0);
    }

    /** Opens the preset-based avatar studio. Compose = upload directly.
     *  "Pick from device" = fall back to the gallery + crop flow. */
    private void openAvatarStudio() {
        new AvatarStudioDialog(this, new AvatarStudioDialog.Callback() {
            @Override public void onAvatarComposed(byte[] jpegBytes) {
                uploadStudioBytes(jpegBytes);
            }
            @Override public void onPickFromDevice() {
                try { avatarPicker.launch("image/*"); }
                catch (Throwable t) {
                    Toast.makeText(SettingsActivity.this,
                            R.string.crop_read_fail, Toast.LENGTH_LONG).show();
                    showAccountDialog();
                }
            }
            @Override public void onClosed() {
                // Back to the account dialog it was opened from
                showAccountDialog();
            }
        }).show();
    }

    /** Writes the composed studio JPEG to cacheDir and uploads it via
     *  AvatarManager so it appears immediately in the toolbar and syncs
     *  with the server. */
    private void uploadStudioBytes(byte[] jpegBytes) {
        String user = com.jotapeveloper.fision.cloud.ServerPrefs.get(this).getUsername();
        if (user == null || user.isEmpty()) {
            Toast.makeText(this, R.string.login_status_unauthenticated,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        java.io.File out = new java.io.File(getCacheDir(),
                "studio_avatar_" + System.currentTimeMillis() + ".jpg");
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
            fos.write(jpegBytes);
        } catch (java.io.IOException e) {
            Toast.makeText(this, R.string.login_err_server, Toast.LENGTH_LONG).show();
            return;
        }
        AvatarManager.get(this).uploadAvatar(user, out, new AvatarManager.UploadCallback() {
            @Override public void onSuccess() {
                rebuildItems();
                out.delete();
            }
            @Override public void onFailure(int code, String reason) {
                Toast.makeText(SettingsActivity.this,
                        R.string.login_err_server, Toast.LENGTH_LONG).show();
                out.delete();
            }
        });
    }

    private void paintAvatarInto(String user, TextView tvInitial,
                                 ShapeableImageView ivAvatar) {
        AvatarManager am = AvatarManager.get(this);
        if (am.hasLocalAvatar(user)) {
            android.graphics.Bitmap bm = ImageDecode.file(
                    am.getLocalFile(user).getAbsolutePath(), 512);
            if (bm != null) {
                ivAvatar.setImageBitmap(bm);
                ivAvatar.setVisibility(View.VISIBLE);
                tvInitial.setVisibility(View.GONE);
                return;
            }
        }
        ivAvatar.setVisibility(View.GONE);
        tvInitial.setVisibility(View.VISIBLE);
    }

    // ---------------- design dialog ----------------
    private void showDesignDialog() {
        View v = getLayoutInflater().inflate(R.layout.design_dialog, null);
        com.google.android.material.switchmaterial.SwitchMaterial swSongColors =
                v.findViewById(R.id.sw_designSongColors);
        MaterialButton bClose = v.findViewById(R.id.b_designClose);

        int[] swatchIds = new int[] {
                R.id.fl_accent_green,
                R.id.fl_accent_blue,
                R.id.fl_accent_purple,
                R.id.fl_accent_amber };
        int[] checkIds = new int[] {
                R.id.iv_accent_green_check,
                R.id.iv_accent_blue_check,
                R.id.iv_accent_purple_check,
                R.id.iv_accent_amber_check };

        com.jotapeveloper.fision.design.AccentColorManager mgr =
                com.jotapeveloper.fision.design.AccentColorManager.get(this);

        AlertDialog dlg = new AlertDialog.Builder(this, R.style.Theme_Fision_BlurDialog)
                .setView(v)
                .setCancelable(true)
                .create();
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        applyActivityBlur();
        dlg.setOnDismissListener(d -> removeActivityBlur());

        // Highlight the currently active swatch.
        Runnable refreshChecks = () -> {
            int active = mgr.getAccentId();
            for (int i = 0; i < checkIds.length; i++) {
                v.findViewById(checkIds[i]).setVisibility(
                        i == active ? View.VISIBLE : View.GONE);
            }
        };
        refreshChecks.run();

        // Applying an accent recreates the Activity so ?attr/colorPrimary can
        // resolve to the new palette. The dialog closes first so removeActivityBlur
        // fires before recreate wipes the window.
        for (int i = 0; i < swatchIds.length; i++) {
            final int accentId = i;
            v.findViewById(swatchIds[i]).setOnClickListener(x -> {
                if (mgr.getAccentId() == accentId) return;
                mgr.setAccentId(accentId);
                dlg.dismiss();
                recreate();
            });
        }

        swSongColors.setChecked(mgr.isSongColorsEnabled());
        swSongColors.setOnCheckedChangeListener((btn, isChecked) ->
                mgr.setSongColorsEnabled(isChecked));

        bClose.setOnClickListener(x -> dlg.dismiss());
        dlg.show();
        // Match the wizard/upload dialog width lock so the swatch row does not
        // reflow when the switch toggles below.
        if (w != null) {
            float density = getResources().getDisplayMetrics().density;
            w.setLayout((int) (320f * density),
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    // ---------------- about dialog ----------------
    private void showAboutDialog() {
        View dlgView = getLayoutInflater().inflate(R.layout.about_dialog, null);
        TextView tvVersion = dlgView.findViewById(R.id.tv_about_version);
        MaterialButton bLicenses = dlgView.findViewById(R.id.b_about_licenses);
        MaterialButton bTour = dlgView.findViewById(R.id.b_about_tour);
        MaterialButton bDemo = dlgView.findViewById(R.id.b_about_demo);
        bDemo.setVisibility(DemoSong.downloadOffered(this) ? View.VISIBLE : View.GONE);
        MaterialButton bClose = dlgView.findViewById(R.id.b_about_close);
        String vName = "?";
        try {
            vName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {}
        tvVersion.setText(getString(R.string.about_version_fmt, vName));

        AlertDialog dlg = new AlertDialog.Builder(this, R.style.Theme_Fision_BlurDialog)
                .setView(dlgView)
                .setCancelable(true)
                .create();
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        applyActivityBlur();
        dlg.setOnDismissListener(d -> removeActivityBlur());
        bLicenses.setOnClickListener(x -> {
            dlg.dismiss();
            startActivity(new Intent(this, LicensesActivity.class));
        });
        bTour.setOnClickListener(x -> {
            dlg.dismiss();
            replayTours();
        });
        bDemo.setOnClickListener(x -> {
            dlg.dismiss();
            LocalDemoDialog.show(this);
        });
        bClose.setOnClickListener(x -> dlg.dismiss());
        dlg.show();
    }

    // ---------------- server test ----------------
    private void runConnectionTest() {
        ServerPrefs sp = ServerPrefs.get(this);
        if (!sp.hasUrl()) {
            Toast.makeText(this, R.string.server_test_no_url, Toast.LENGTH_LONG).show();
            return;
        }
        ApiClient.get(this).notifyConfigChanged();
        FisionApi api = ApiClient.get(this).api();
        if (api == null) {
            Toast.makeText(this, R.string.server_test_fail, Toast.LENGTH_LONG).show();
            return;
        }
        View dlgView = LayoutInflater.from(this).inflate(R.layout.ping_dialog, null);
        ProgressBar spinner = dlgView.findViewById(R.id.pb_pingSpinner);
        ImageView ivResult = dlgView.findViewById(R.id.iv_pingResult);
        TextView tvText = dlgView.findViewById(R.id.tv_pingText);
        MaterialButton bClose = dlgView.findViewById(R.id.b_pingClose);

        AlertDialog dlg = new AlertDialog.Builder(this, R.style.Theme_Fision_BlurDialog)
                .setView(dlgView)
                .setCancelable(false)
                .create();
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        applyActivityBlur();
        dlg.setOnDismissListener(d -> removeActivityBlur());
        dlg.show();

        final Call<Map<String, Object>> call = api.health();
        final boolean[] finished = {false};
        final Handler handler = new Handler(Looper.getMainLooper());

        Runnable showFail = () -> {
            spinner.setVisibility(View.GONE);
            ivResult.setImageResource(R.drawable.ic_cross_circle);
            ivResult.setImageTintList(android.content.res.ColorStateList.valueOf(
                    ContextCompat.getColor(this, R.color.cloud_offline)));
            ivResult.setVisibility(View.VISIBLE);
            tvText.setText(R.string.server_test_fail);
            bClose.setVisibility(View.VISIBLE);
        };
        Runnable showOk = () -> {
            spinner.setVisibility(View.GONE);
            ivResult.setImageResource(R.drawable.ic_check_circle);
            ivResult.setImageTintList(android.content.res.ColorStateList.valueOf(
                    com.jotapeveloper.fision.design.AccentColorManager.resolveAccent(this)));
            ivResult.setVisibility(View.VISIBLE);
            tvText.setText(R.string.server_test_ok);
            bClose.setVisibility(View.VISIBLE);
        };

        handler.postDelayed(() -> {
            if (finished[0]) return;
            finished[0] = true;
            try { call.cancel(); } catch (Throwable ignored) {}
            tvText.setText(R.string.server_test_timeout);
            showFail.run();
        }, 5000);

        bClose.setOnClickListener(v -> dlg.dismiss());

        call.enqueue(new Callback<Map<String, Object>>() {
            @Override public void onResponse(Call<Map<String, Object>> c, Response<Map<String, Object>> r) {
                if (finished[0]) return;
                finished[0] = true;
                handler.removeCallbacksAndMessages(null);
                if (r.isSuccessful()) {
                    showOk.run();
                    CloudRepository.get(SettingsActivity.this).notifyConfigChanged();
                } else {
                    tvText.setText(getString(R.string.server_test_fail) + " (HTTP " + r.code() + ")");
                    showFail.run();
                }
            }
            @Override public void onFailure(Call<Map<String, Object>> c, Throwable t) {
                if (finished[0]) return;
                finished[0] = true;
                handler.removeCallbacksAndMessages(null);
                showFail.run();
            }
        });
    }

    // ---------------- blur helpers ----------------
    private void applyActivityBlur() {
        BlurDialogs.applyBlur(this);
    }

    private void removeActivityBlur() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getWindow().getDecorView().setRenderEffect(null);
        }
    }

    public void closeSettings(View view) { onBackPressed(); }
}
