package app.frequencymobile.radio;

import static app.frequencymobile.radio.RadioGraphic.Icon.*;

import android.animation.ArgbEvaluator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.OptIn;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionResult;
import androidx.media3.session.SessionToken;
import com.google.common.util.concurrent.ListenableFuture;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;

@OptIn(markerClass = UnstableApi.class)
public final class MainActivity extends Activity {
    private static final String CHANGELOG_DISMISSED = "changelog_dismissed_release";
    // Bump this when publishing new notes without changing the Android version code.
    private static final int CHANGELOG_REVISION = 2;
    private static final String SOURCE_HINT_DISABLED = "source_hint_disabled";
    private static final int BACKGROUND = 0xff10131b;
    private static final int SURFACE = 0xff191f2b;
    private static final int RAISED = 0xff242d40;
    private static final int LINE = 0xff323c50;
    private static final int TEXT = 0xfff5f7ff;
    private static final int MUTED = 0xffa7b3c8;
    private static final int ICE = 0xffc1d9fc;
    private static final int INK = 0xff131f33;
    private static final int CHARCOAL = 0xff161313;
    private static final int GALLERY_PANEL = 0xff272321;
    private static final int GALLERY_EDGE = 0xff423a36;
    private static final int WARM_TEXT = 0xffffefdd;
    private static final int WARM_MUTED = 0xffc9b9ae;
    private static final int CORAL = 0xffff836d;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final List<Tile> visibleTiles = new ArrayList<>();
    private final List<GameCard> visibleGameCards = new ArrayList<>();
    private Catalog catalog;
    private List<Catalog.Station> shownAvailable = java.util.Collections.emptyList();
    private List<Catalog.Station> shownStations = java.util.Collections.emptyList();
    private boolean shownCatalogueRestoring;
    private final Runnable discoveryListener = this::refreshDiscovery;
    private SharedPreferences preferences;
    private Set<String> favourites;
    private Catalog.Game game;
    private BrowseLayout browseLayout;
    private boolean browsingFavourites;
    private boolean browsingGames;
    private int browseScroll;
    private int gamesScroll;
    private int savedFavouritesScroll;
    private Bundle stationScrolls = new Bundle();
    private Catalog.Station pendingTune;
    private boolean pendingFavouriteTune;
    private String orderMessage;
    private final Runnable clearOrderMessage = () -> {
        orderMessage = null;
        updateDiscoveryFooters();
    };
    private int pendingDirection;
    private Catalog.Station lastShownStation;
    private boolean unavailable;
    private LinearLayout root, header, content, tabs;
    private ScrollView scroll;
    private ScrollView gamePickerScroll;
    private TextView discoveryFooter, gamePickerFooter;
    private TextView findRadiosDisplay, findRadiosStatus;
    private StationScale findRadiosScale;
    private Controls mini;
    private Controls expanded;
    // Sheets and the full-screen radio have separate lifetimes; settings sit above the radio.
    private Dialog radioDialog;
    private Dialog openDialog;
    private AlertDialog settingsChoiceDialog;
    private AlertDialog recordingDialog;
    private AlertDialog changelogDialog;
    private PopupWindow controlHint;
    private View hintAnchor;
    private String hintMessage;
    private ShuffleButton headerShuffle;
    private final ReleaseCheck updates = new ReleaseCheck(this);
    private MediaController controller;
    private ListenableFuture<MediaController> controllerFuture;

    private final Player.Listener playerListener = new Player.Listener() {
        @Override public void onEvents(Player player, Player.Events events) {
            updatePlayback();
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener = (prefs, key) -> {
        if (RadioService.FAVOURITES_KEY.equals(key)) refreshFavourites();
        else if (StationExclusions.KEY.equals(key)) {
            if (catalog.excluded(pendingTune)) pendingTune = null;
            if (gamePickerScroll != null) renderGamePicker();
            renderContent(scroll.getScrollY());
            updatePlayback();
        } else if (ShuffleScope.KEY.equals(key)) updateShuffleIndicators();
        else if (RadioService.FAVOURITES_PLAYBACK.equals(key) && expanded != null) updatePlayback();
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        catalog = Catalog.get(this);
        preferences = getSharedPreferences(RadioService.PREFS, MODE_PRIVATE);
        favourites = new HashSet<>(preferences.getStringSet(RadioService.FAVOURITES_KEY, java.util.Collections.emptySet()));
        game = findGame(preferences.getString("game", Catalog.DEFAULT_GAME));
        browseLayout = BrowseLayout.GALLERY;
        browsingGames = usesGallery() && !preferences.contains("game")
                && !catalog.discovery.scanRequested();
        if (state != null) {
            browsingFavourites = state.getBoolean("favourites_tab");
            browseScroll = state.getInt("browse_scroll");
            browsingGames = usesGallery() && state.getBoolean("games_page");
            gamesScroll = state.getInt("games_scroll");
            savedFavouritesScroll = state.getInt("favourites_scroll");
            Bundle saved = state.getBundle("station_scrolls");
            if (saved != null) stationScrolls = saved;
        }

        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            window.setNavigationBarContrastEnforced(false);
        }
        root = vertical();
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                var padding = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(padding.left, padding.top, padding.right, padding.bottom);
                return WindowInsets.CONSUMED;
            }
            return insets;
        });
        setContentView(root);

        header = vertical();
        root.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        content = vertical();
        scroll.addView(content, new ScrollView.LayoutParams(MATCH, WRAP));
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        tabs = horizontal();
        tabs.setPadding(dp(14), 0, dp(14), 0);
        root.addView(tabs, new LinearLayout.LayoutParams(MATCH, dp(58)));
        discoveryFooter = newPlayerFooter();
        root.addView(discoveryFooter, new LinearLayout.LayoutParams(MATCH, WRAP));
        applyBrowseChrome();
        renderContent(usesGallery() ? galleryScroll() : browseScroll);
        updatePlayback();
        if (state != null && state.getBoolean("now_playing")) root.post(this::showNowPlaying);
        if (state == null) playFromSearch(getIntent());
        root.post(this::showChangelog);
    }

    private void showChangelog() {
        String release = BuildConfig.VERSION_CODE + ":" + CHANGELOG_REVISION;
        if (isFinishing() || isDestroyed() || release.equals(preferences.getString(CHANGELOG_DISMISSED, ""))) return;

        Runnable acknowledge = () -> preferences.edit().putString(CHANGELOG_DISMISSED, release).apply();
        changelogDialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.changelog_title, BuildConfig.VERSION_NAME))
                .setMessage(R.string.changelog_details)
                .setPositiveButton(R.string.changelog_dismiss, (dialog, which) -> acknowledge.run())
                .setOnCancelListener(dialog -> acknowledge.run())
                .create();
        changelogDialog.setCanceledOnTouchOutside(false);
        changelogDialog.setOnDismissListener(dialog -> changelogDialog = null);
        changelogDialog.show();
    }

    private boolean usesGallery() {
        return browseLayout == BrowseLayout.GALLERY;
    }

    private void applyBrowseChrome() {
        boolean gallery = usesGallery();
        root.setBackgroundColor(gallery ? CHARCOAL : BACKGROUND);
        header.removeAllViews();
        headerShuffle = null;
        if (!gallery) renderOriginalHeader();
        int padding = dp(gallery ? 12 : 20);
        content.setPadding(padding, dp(6), padding, dp(16));
        if (discoveryFooter != null) {
            discoveryFooter.setTextColor(gallery ? WARM_MUTED : ICE);
            discoveryFooter.setBackground(background(gallery ? GALLERY_PANEL : SURFACE, 6, 0));
        }
        if (mini != null) root.removeView(mini.container);
        mini = new Controls(false);
        LinearLayout.LayoutParams miniMargin = new LinearLayout.LayoutParams(MATCH, dp(gallery ? 64 : 68));
        miniMargin.setMargins(dp(gallery ? 12 : 14), dp(6), dp(gallery ? 12 : 14), dp(2));
        root.addView(mini.container, root.indexOfChild(tabs), miniMargin);
        renderTabs();
    }

    private void renderOriginalHeader() {
        LinearLayout row = horizontal();
        row.setPadding(dp(20), dp(5), dp(20), dp(5));
        ImageView brand = new ImageView(this);
        brand.setImageResource(R.mipmap.ic_launcher);
        row.addView(brand, new LinearLayout.LayoutParams(dp(37), dp(37)));
        TextView title = text(getString(R.string.app_name), 22, TEXT, true);
        title.setLetterSpacing(-.035f);
        singleLine(title);
        LinearLayout.LayoutParams titleMargin = new LinearLayout.LayoutParams(0, WRAP, 1);
        titleMargin.leftMargin = dp(10);
        row.addView(title, titleMargin);
        LinearLayout shuffle = horizontal();
        shuffle.setGravity(Gravity.CENTER);
        shuffle.setPadding(dp(10), 0, dp(12), 0);
        shuffle.addView(new RadioGraphic(this, SHUFFLE, ICE, 18),
                new LinearLayout.LayoutParams(dp(24), MATCH));
        TextView shuffleLabel = text("Order", 13, TEXT, true);
        shuffleLabel.setPadding(dp(4), 0, 0, 0);
        shuffle.addView(shuffleLabel);
        headerShuffle = new ShuffleButton(shuffle, WRAP, SURFACE, 14, LINE);
        row.addView(headerShuffle, new LinearLayout.LayoutParams(WRAP, dp(48)));
        header.addView(row, new LinearLayout.LayoutParams(MATCH, dp(58)));
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        playFromSearch(intent);
    }

    private void playFromSearch(Intent intent) {
        if (!android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH.equals(intent.getAction())) return;
        String query = intent.getStringExtra(android.app.SearchManager.QUERY);
        catalog.discovery.localCatalogue().addListener(() -> {
            if (!isDestroyed() && !isFinishing() && intent == getIntent()) playRestoredSearch(query);
        }, this::runOnUiThread);
    }

    private void playRestoredSearch(String query) {
        Catalog.Station station = new RadioLibrary(this, catalog)
                .stationForSearch(query == null ? "" : query, currentStation());
        if (station == null) Toast.makeText(this, R.string.no_matching_station, Toast.LENGTH_SHORT).show();
        else tune(station);
    }

    @Override protected void onStart() {
        super.onStart();
        updates.start();
        catalog.discovery.addDiscoveryListener(discoveryListener);
        catalog.discovery.setInUse(this, true);
        refreshDiscovery();
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        updateShuffleIndicators();
        refreshFavourites();
        unavailable = false;
        SessionToken token = new SessionToken(this, new ComponentName(this, RadioService.class));
        ListenableFuture<MediaController> request = new MediaController.Builder(this, token)
                .setListener(new MediaController.Listener() {
                    @Override public void onExtrasChanged(MediaController player, Bundle extras) {
                        if (player == controller) updatePlayback();
                    }
                })
                .buildAsync();
        controllerFuture = request;
        request.addListener(() -> {
            if (controllerFuture != request) return;
            try {
                controller = request.get();
            } catch (Exception error) {
                unavailable = true;
            }
            if (controller != null) {
                controller.addListener(playerListener);
                if (pendingDirection != 0) {
                    step(pendingDirection > 0);
                } else if (pendingTune != null) {
                    Catalog.Station station = pendingTune;
                    pendingTune = null;
                    tune(station, pendingFavouriteTune);
                }
            }
            updatePlayback();
        }, command -> root.post(command));
    }

    @Override protected void onStop() {
        dismissControlHint();
        if (recordingDialog != null) recordingDialog.dismiss();
        preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener);
        catalog.discovery.removeDiscoveryListener(discoveryListener);
        catalog.discovery.setInUse(this, false);
        if (controller != null) controller.removeListener(playerListener);
        if (controllerFuture != null) MediaController.releaseFuture(controllerFuture);
        controller = null;
        controllerFuture = null;
        updates.stop();
        root.removeCallbacks(clearOrderMessage);
        orderMessage = null;
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (usesGallery()) rememberGalleryScroll();
        state.putBoolean("favourites_tab", browsingFavourites);
        state.putInt("browse_scroll", usesGallery() || browsingFavourites ? browseScroll : scroll.getScrollY());
        state.putBoolean("games_page", browsingGames);
        state.putInt("games_scroll", gamesScroll);
        state.putInt("favourites_scroll", savedFavouritesScroll);
        state.putBundle("station_scrolls", stationScrolls);
        state.putBoolean("now_playing", expanded != null);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        updates.destroy();
        if (changelogDialog != null) changelogDialog.dismiss();
        if (settingsChoiceDialog != null) settingsChoiceDialog.dismiss();
        if (recordingDialog != null) recordingDialog.dismiss();
        if (openDialog != null) openDialog.dismiss();
        if (radioDialog != null) radioDialog.dismiss();
        super.onDestroy();
    }

    private Catalog.Game findGame(String id) {
        for (Catalog.Game entry : catalog.games) if (entry.id.equals(id)) return entry;
        return catalog.station(Catalog.DEFAULT_STATION).game;
    }

    @Override public void onBackPressed() {
        if (usesGallery() && !browsingGames && openDialog == null && radioDialog == null) showTab(false);
        else super.onBackPressed();
    }

    private void renderTabs() {
        tabs.removeAllViews();
        boolean gallery = usesGallery();
        addTab(gallery ? "Games" : "Browse", gallery ? GAMEPAD : GRID, !browsingFavourites, () -> showTab(false));
        addTab("Favourites", HEART, browsingFavourites, () -> showTab(true));
        if (!gallery) addTab("Settings", SETTINGS, false, this::showSettings);
    }

    private void addTab(String name, RadioGraphic.Icon icon, boolean selected, Runnable action) {
        LinearLayout tab = vertical();
        tab.setGravity(Gravity.CENTER);
        boolean gallery = usesGallery();
        int tint = gallery ? selected ? CORAL : WARM_MUTED : selected ? ICE : MUTED;
        tab.addView(new RadioGraphic(this, icon, tint, 21),
                new LinearLayout.LayoutParams(dp(28), dp(24)));
        TextView label = text(name, 11, gallery && selected ? WARM_TEXT : tint, selected);
        label.setGravity(Gravity.CENTER);
        tab.addView(label);
        if (gallery) {
            View underline = new View(this);
            underline.setBackground(background(selected ? CORAL : Color.TRANSPARENT, 2, 0));
            LinearLayout.LayoutParams marker = new LinearLayout.LayoutParams(dp(35), dp(2));
            marker.topMargin = dp(4);
            tab.addView(underline, marker);
        }
        tab.setSelected(selected);
        clickable(tab, name, action, 0, 14, 0);
        tabs.addView(tab, new LinearLayout.LayoutParams(0, MATCH, 1));
    }

    private void showTab(boolean favouritesTab) {
        if (usesGallery()) {
            if (favouritesTab ? browsingFavourites : browsingGames) return;
            rememberGalleryScroll();
            browsingFavourites = favouritesTab;
            browsingGames = !favouritesTab;
            renderTabs();
            renderContent(galleryScroll());
            updatePlayback();
            return;
        }
        if (browsingFavourites == favouritesTab) return;
        if (!browsingFavourites) browseScroll = scroll.getScrollY();
        browsingFavourites = favouritesTab;
        renderTabs();
        renderContent(favouritesTab ? 0 : browseScroll);
        updatePlayback();
    }

    private void rememberGalleryScroll() {
        int position = scroll.getScrollY();
        if (browsingGames) gamesScroll = position;
        else if (browsingFavourites) savedFavouritesScroll = position;
        else stationScrolls.putInt(game.id, position);
    }

    private int galleryScroll() {
        if (browsingGames) return gamesScroll;
        if (browsingFavourites) return savedFavouritesScroll;
        return stationScrolls.getInt(game.id);
    }

    private void changeBrowseLayout(BrowseLayout selected) {
        if (browseLayout == selected) return;
        if (usesGallery()) rememberGalleryScroll();
        else if (!browsingFavourites) browseScroll = scroll.getScrollY();
        browseLayout = selected;
        browseLayout.save(preferences);
        browsingGames = usesGallery() && !browsingFavourites && shownAvailable.isEmpty();
        applyBrowseChrome();
        renderContent(usesGallery() ? galleryScroll() : browsingFavourites ? 0 : browseScroll);
        updatePlayback();
    }

    private void showRadioSettings() {
        if (expanded != null && radioDialog != null) showSettings();
    }

    private void showSettings() {
        if (openDialog != null || isFinishing() || isDestroyed()) return;
        LinearLayout page = vertical();
        LinearLayout title = horizontal();
        title.setPadding(0, 0, 0, dp(6));
        title.addView(text("Settings", 24, TEXT, true), new LinearLayout.LayoutParams(0, WRAP, 1));
        title.addView(text(BuildConfig.VERSION_NAME, 13, MUTED, false));
        page.addView(title);

        LinearLayout controls = vertical();
        addPlaybackSetting(controls, R.string.skin_heading, NowPlayingSkin.values(),
                NowPlayingSkin.selected(preferences), skin -> skin.label, skin -> {
                    skin.save(preferences);
                    refreshRadioSkin();
                });
        addPlaybackSetting(controls, R.string.background_heading, BackgroundMode.values(),
                BackgroundMode.selected(preferences), mode -> mode.label, mode -> {
                    mode.save(preferences);
                    refreshRadioSkin();
                });
        addPlaybackSetting(controls, R.string.tuning_effect_heading, TuningEffect.values(),
                TuningEffect.selected(preferences), effect -> effect.label, effect -> effect.save(preferences));
        addDataModeSetting(controls, false);
        addDataModeSetting(controls, true);

        LinearLayout library = vertical();
        TextView sources = text("Radio library", 17, TEXT, true);
        sources.setPadding(0, dp(8), 0, dp(2));
        library.addView(sources);
        TextView status = text(catalog.discovery.discoveryStatus(), 14, MUTED, false);
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setPadding(0, 0, 0, dp(4));
        library.addView(status);
        TextView scan = settingsAction(catalog.discovery.scanRequested() ? "Check stations now" : "Scan for radios", () -> {
            openDialog.dismiss();
            catalog.discovery.requestScan();
        });
        TextView discovery = settingsAction("Discovery details", () -> {
            openDialog.dismiss();
            showDiscoveryDetails();
        });
        addSettingsPair(library, scan, discovery);
        addSettingsPair(library,
                settingsAction("Playback details", this::showPlaybackDetails),
                settingsInfoAction(R.string.android_auto_heading, R.string.android_auto_setup));
        addSettingsPair(library,
                settingsInfoAction(R.string.credits_heading,
                        R.string.credit_original_project, R.string.credit_fm_sweep),
                settingsAction("Check for updates", () -> updates.checkNow(true)));

        var screen = getResources().getConfiguration();
        if (screen.screenWidthDp >= 560 && screen.screenHeightDp < 460) {
            addSettingsPair(page, controls, library);
        } else {
            page.addView(controls);
            page.addView(library);
        }
        ScrollView settings = new ScrollView(this);
        settings.addView(page);
        showSheet(settings);
    }

    private void addDataModeSetting(LinearLayout page, boolean metered) {
        int title = metered ? R.string.data_metered_heading : R.string.data_wifi_heading;
        String key = PreloadPolicy.Profile.key(metered);
        PreloadPolicy.Profile selected = PreloadPolicy.Profile.selected(metered, preferences.getString(key, null));
        addSettingsSummary(page, title, selected.label, value -> {
            PreloadPolicy.Profile current = PreloadPolicy.Profile.selected(metered, preferences.getString(key, null));
            LinearLayout choices = vertical();
            choices.setPadding(dp(20), dp(8), dp(20), dp(8));
            choices.addView(text(getString(R.string.data_estimate_note), 14, MUTED, false));
            android.widget.RadioGroup group = new android.widget.RadioGroup(this);
            group.setOrientation(android.widget.RadioGroup.VERTICAL);
            PreloadPolicy.Profile[] profiles = PreloadPolicy.Profile.values();
            int[] ids = new int[profiles.length];
            for (PreloadPolicy.Profile profile : profiles) {
                android.widget.RadioButton radio = new android.widget.RadioButton(this);
                int id = View.generateViewId();
                ids[profile.ordinal()] = id;
                radio.setId(id);
                radio.setText(profile.option);
                radio.setTextColor(TEXT);
                radio.setTextSize(15);
                radio.setMinHeight(dp(56));
                group.addView(radio);
            }
            group.check(ids[current.ordinal()]);
            choices.addView(group);
            ScrollView scroll = new ScrollView(this);
            scroll.addView(choices);
            showSettingsChoice(new AlertDialog.Builder(this).setTitle(title)
                    .setView(scroll)
                    .setPositiveButton(R.string.data_apply, (dialog, which) -> {
                        int checked = group.getCheckedRadioButtonId();
                        for (PreloadPolicy.Profile profile : profiles) {
                            if (ids[profile.ordinal()] != checked) continue;
                            preferences.edit().putString(key, profile.name()).apply();
                            value.setText(profile.label);
                            break;
                        }
                    })
                    .setNegativeButton(android.R.string.cancel, null));
        });
    }

    private <T extends Enum<T>> void addPlaybackSetting(LinearLayout page, int title, T[] options, T selected,
            ToIntFunction<T> label, Consumer<T> save) {
        String[] names = new String[options.length];
        for (T option : options) names[option.ordinal()] = getString(label.applyAsInt(option));
        addSettingsSummary(page, title, label.applyAsInt(selected), value -> {
            int checked = java.util.Arrays.asList(names).indexOf(value.getText().toString());
            showSettingsChoice(new AlertDialog.Builder(this).setTitle(title)
                    .setSingleChoiceItems(names, checked, (dialog, choice) -> {
                        save.accept(options[choice]);
                        value.setText(names[choice]);
                        dialog.dismiss();
                    }).setNegativeButton(android.R.string.cancel, null));
        });
    }

    private TextView addSettingsSummary(LinearLayout page, int title, int selected, Consumer<TextView> action) {
        LinearLayout row = horizontal();
        row.setMinimumHeight(dp(48));
        row.setPadding(dp(8), dp(4), dp(8), dp(4));
        row.addView(text(getString(title), 16, TEXT, true), new LinearLayout.LayoutParams(0, WRAP, 1));
        TextView value = text(getString(selected), 14, ICE, false);
        value.setGravity(Gravity.END);
        row.addView(value);
        clickable(row, null, () -> action.accept(value), SURFACE, 8, 0);
        page.addView(row);
        return value;
    }

    private void addSettingsPair(LinearLayout parent, View start, View end) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, WRAP, 1);
        first.setMarginEnd(dp(6));
        row.addView(start, first);
        row.addView(end, new LinearLayout.LayoutParams(0, WRAP, 1));
        parent.addView(row);
    }

    private TextView settingsAction(String label, Runnable action) {
        TextView row = text(label, 14, ICE, true);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinHeight(dp(48));
        row.setPadding(dp(8), dp(3), dp(8), dp(3));
        clickable(row, label, action, SURFACE, 8, 0);
        return row;
    }

    private TextView settingsInfoAction(int title, int... messages) {
        String label = getString(title);
        return settingsAction(label, () -> showSettingsInfo(label, messages));
    }

    private void showSettingsInfo(String title, int... messages) {
        openDialog.dismiss();
        LinearLayout page = vertical();
        page.addView(text(title, 24, TEXT, true));
        for (int message : messages) {
            TextView body = text("", 14, MUTED, false);
            body.setText(getText(message));
            body.setLinkTextColor(ICE);
            if (body.getUrls().length > 0) {
                body.setMovementMethod(LinkMovementMethod.getInstance());
            }
            body.setPadding(0, dp(8), 0, 0);
            page.addView(body);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(page);
        showSheet(scroll, this::showSettings);
    }

    private void showDiscoveryDetails() {
        LinearLayout page = vertical();
        page.addView(text("Radio library", 24, TEXT, true));
        ScrollView details = new ScrollView(this);
        details.addView(text(catalog.discovery.discoveryReport(false), 14, TEXT, false));
        int height = Math.min(370, getResources().getConfiguration().screenHeightDp / 2);
        page.addView(details, new LinearLayout.LayoutParams(MATCH, dp(height)));
        TextView copy = text("Copy report", 15, ICE, true);
        copy.setGravity(Gravity.CENTER);
        page.addView(copy, new LinearLayout.LayoutParams(MATCH, dp(48)));
        clickable(copy, "Copy report", () -> {
            String report = catalog.discovery.discoveryReport(true);
            getSystemService(ClipboardManager.class)
                    .setPrimaryClip(ClipData.newPlainText("GTA Radio discovery report", report));
            Toast.makeText(this, "Report copied", Toast.LENGTH_SHORT).show();
        }, SURFACE, 8, 0);
        showSheet(page, this::showSettings);
    }

    private void showPlaybackDetails() {
        if (controller == null || openDialog == null) {
            Toast.makeText(this, "Playback details are unavailable", Toast.LENGTH_SHORT).show();
            return;
        }
        Dialog settings = openDialog;
        var request = controller.sendCustomCommand(RadioService.PLAYBACK_DETAILS, Bundle.EMPTY);
        request.addListener(() -> {
            if (openDialog != settings || isDestroyed()) return;
            try {
                SessionResult result = request.get();
                String report = result.extras.getString(RadioService.PLAYBACK_REPORT);
                if (report != null) {
                    settings.dismiss();
                    LinearLayout page = vertical();
                    page.addView(text("Playback details", 24, TEXT, true));
                    ScrollView scroll = new ScrollView(this);
                    TextView details = text(report, 12, TEXT, false);
                    details.setTypeface(Typeface.MONOSPACE);
                    details.setTextIsSelectable(true);
                    details.setPadding(0, dp(9), 0, dp(9));
                    scroll.addView(details);
                    int height = Math.min(348, getResources().getConfiguration().screenHeightDp / 2);
                    page.addView(scroll, new LinearLayout.LayoutParams(MATCH, dp(height)));
                    TextView copy = text("Copy playback details", 15, ICE, true);
                    copy.setGravity(Gravity.CENTER);
                    page.addView(copy, new LinearLayout.LayoutParams(MATCH, dp(48)));
                    clickable(copy, "Copy playback details", () -> {
                        getSystemService(ClipboardManager.class)
                                .setPrimaryClip(ClipData.newPlainText("Playback details", report));
                        Toast.makeText(this, "Playback details copied", Toast.LENGTH_SHORT).show();
                    }, SURFACE, 8, 0);
                    showSheet(page, this::showSettings);
                    return;
                }
            } catch (Exception ignored) {
                // A disconnected player has no current report.
            }
            Toast.makeText(this, "Playback details are unavailable", Toast.LENGTH_SHORT).show();
        }, root::post);
    }

    private void renderContent(int position) {
        dismissControlHint();
        content.removeAllViews();
        visibleTiles.clear();
        visibleGameCards.clear();
        findRadiosDisplay = null;
        findRadiosStatus = null;
        findRadiosScale = null;
        boolean restoring = catalog.discovery.catalogueRestoring();
        shownCatalogueRestoring = restoring;
        shownAvailable = catalog.visibleStations(catalog.stations);
        boolean gallery = usesGallery();
        List<Catalog.Station> stations = stationsForPage(shownAvailable);
        shownStations = stations;
        if (gallery) renderGalleryHeader(restoring);
        if (gallery && browsingGames) {
            renderGames(restoring);
        } else if (browsingFavourites) {
            if (!gallery) {
                TextView heading = text("Favourites", 29, TEXT, true);
                heading.setLetterSpacing(-.04f);
                heading.setPadding(0, dp(8), 0, dp(14));
                content.addView(heading);
            }
            if (stations.isEmpty() && restoring) {
                content.addView(text("Loading stations…", 14, gallery ? WARM_MUTED : MUTED, false));
            } else if (stations.isEmpty()) {
                LinearLayout empty = vertical();
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(16), dp(24), dp(16), dp(24));
                empty.setBackground(background(gallery ? GALLERY_PANEL : SURFACE, 18, gallery ? GALLERY_EDGE : LINE));
                empty.addView(new RadioGraphic(this, HEART, gallery ? CORAL : ICE, 26),
                        new LinearLayout.LayoutParams(dp(36), dp(42)));
                boolean haveSaved = !favourites.isEmpty();
                empty.addView(text(haveSaved ? "Saved stations unavailable" : "No saved stations", 18,
                        gallery ? WARM_TEXT : TEXT, true));
                TextView hint = text(haveSaved ? "Stations return here when their sources are working."
                        : "Tap the heart on a station to save it here.", 14, gallery ? WARM_MUTED : MUTED, false);
                hint.setGravity(Gravity.CENTER);
                hint.setPadding(0, dp(6), 0, 0);
                empty.addView(hint);
                content.addView(empty, new LinearLayout.LayoutParams(MATCH, WRAP));
            }
        } else if (gallery) {
            if (stations.isEmpty()) {
                if (restoring) {
                    content.addView(text("Loading stations…", 14, WARM_MUTED, false));
                } else if (shownAvailable.isEmpty() || !catalog.discovery.initialScanComplete()) {
                    renderFindRadios();
                } else {
                    TextView unavailable = text("No playable stations for this game", 15, WARM_MUTED, false);
                    unavailable.setPadding(dp(4), dp(12), dp(4), 0);
                    content.addView(unavailable);
                }
            }
        } else {
            renderGame();
            LinearLayout heading = horizontal();
            heading.setPadding(0, dp(18), 0, dp(10));
            TextView name = text("Stations", 25, TEXT, true);
            name.setLetterSpacing(-.035f);
            heading.addView(name, new LinearLayout.LayoutParams(0, WRAP, 1));
            if (!restoring) heading.addView(text(stations.size() + " stations", 13, MUTED, false));
            content.addView(heading, new LinearLayout.LayoutParams(MATCH, WRAP));
            if (restoring) {
                content.addView(text("Loading stations…", 14, MUTED, false));
            } else if (shownAvailable.isEmpty() || !catalog.discovery.initialScanComplete()) {
                renderFindRadios();
            }
        }
        int width = getResources().getConfiguration().screenWidthDp;
        int columns = width >= 750 ? 4 : width >= 560 ? 3 : 2;
        int height = gallery ? (browsingFavourites ? 119 : 110) : (browsingFavourites ? 125 : 116);
        renderGrid(stations.size(), columns, height, index -> {
            Tile tile = new Tile(stations.get(index));
            visibleTiles.add(tile);
            return tile.container;
        });
        updateDiscoveryFooters();
        scroll.post(() -> scroll.scrollTo(0, position));
    }

    private void renderGrid(int size, int columns, int height, IntFunction<View> item) {
        int gap = dp(usesGallery() ? 8 : 10);
        for (int first = 0; first < size; first += columns) {
            LinearLayout row = horizontal();
            row.setGravity(Gravity.TOP);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(MATCH, WRAP);
            rowParams.bottomMargin = gap;
            content.addView(row, rowParams);
            for (int column = 0; column < columns; column++) {
                LinearLayout.LayoutParams tileParams = new LinearLayout.LayoutParams(0, dp(height), 1);
                tileParams.setMarginStart(column == 0 ? 0 : gap);
                int index = first + column;
                row.addView(index < size ? item.apply(index) : new View(this), tileParams);
            }
        }
    }

    private void renderGalleryHeader(boolean restoring) {
        header.removeAllViews();
        LinearLayout actions = horizontal();
        actions.setPaddingRelative(dp(14), dp(2), dp(6), 0);
        boolean stationsPage = !browsingGames && !browsingFavourites;
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(0, WRAP, 1);
        if (stationsPage) {
            LinearLayout back = horizontal();
            back.addView(new RadioGraphic(this, BACK, WARM_TEXT, 20), new LinearLayout.LayoutParams(dp(22), MATCH));
            TextView label = text("Games", 16, WARM_TEXT, true);
            label.setPaddingRelative(0, 0, dp(10), 0);
            back.addView(label);
            clickable(back, "Back to games", () -> showTab(false), Color.TRANSPARENT, 10, 0);
            actions.addView(back, new LinearLayout.LayoutParams(WRAP, dp(48)));
            actions.addView(new View(this), space);
        } else {
            TextView heading = text(browsingGames ? "Games" : "Favourites", 30, WARM_TEXT, true);
            heading.setLetterSpacing(-.04f);
            singleLine(heading);
            if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
            actions.addView(heading, space);
        }
        if (browsingGames && !shownAvailable.isEmpty()) {
            actions.addView(gameSortButton(false), new LinearLayout.LayoutParams(WRAP, dp(48)));
        }
        actions.addView(iconButton(SETTINGS, WARM_TEXT, "Settings", this::showSettings, 0, 12),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        header.addView(actions, new LinearLayout.LayoutParams(MATCH, dp(stationsPage ? 50 : 62)));
        if (!stationsPage) return;

        LinearLayout summary = horizontal();
        summary.setPaddingRelative(dp(16), 0, dp(16), dp(10));
        ImageView badge = Artwork.image(this, game.art("badge"));
        LinearLayout.LayoutParams badgeSize = new LinearLayout.LayoutParams(dp(48), dp(48));
        badgeSize.setMarginEnd(dp(12));
        summary.addView(badge, badgeSize);
        LinearLayout words = vertical();
        TextView title = text(game.name, 26, WARM_TEXT, true);
        title.setLetterSpacing(-.035f);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        words.addView(title);
        if (!restoring) {
            TextView count = text(stationCount(shownStations.size()), 14, WARM_MUTED, false);
            count.setPadding(0, dp(4), 0, 0);
            words.addView(count);
        }
        summary.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1));
        bindGameOptions(summary, game);
        header.addView(summary, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private View gameSortButton(boolean picker) {
        boolean compact = picker || getResources().getConfiguration().screenWidthDp < 350
                || getResources().getConfiguration().fontScale > 1.25f;
        LinearLayout button = horizontal();
        button.setGravity(Gravity.CENTER);
        button.setMinimumWidth(dp(48));
        LinearLayout chip = horizontal();
        chip.setPaddingRelative(dp(10), 0, dp(10), 0);
        RadioGraphic icon = new RadioGraphic(this, SORT_GAMES, picker ? ICE : CORAL, 19);
        chip.addView(icon, new LinearLayout.LayoutParams(dp(20), MATCH));
        TextView label = text("", 13, WARM_TEXT, true);
        if (!compact) {
            chip.setBackground(background(GALLERY_PANEL, 18, GALLERY_EDGE));
            label.setPaddingRelative(dp(6), 0, dp(2), 0);
            chip.addView(label);
        }
        button.addView(chip, new LinearLayout.LayoutParams(WRAP, dp(36)));
        Runnable reflectOrder = () -> {
            boolean oldest = catalog.oldestFirst();
            icon.setScaleY(oldest ? -1 : 1);
            String order = getString(oldest ? R.string.games_oldest : R.string.games_newest);
            label.setText(order);
            String description = getString(R.string.games_sort, order,
                    getString(oldest ? R.string.games_newest : R.string.games_oldest));
            button.setContentDescription(description);
            button.setTooltipText(description);
        };
        clickable(button, "", () -> {
            catalog.toggleGameOrder();
            gamesScroll = 0;
            if (picker) {
                reflectOrder.run();
                renderGamePicker(0);
            } else {
                renderContent(0);
                updatePlayback();
            }
        }, 0, 18, 0);
        reflectOrder.run();
        return button;
    }

    private void renderGames(boolean restoring) {
        if (restoring) {
            content.addView(text("Loading games…", 14, WARM_MUTED, false));
            return;
        }
        if (shownAvailable.isEmpty()) {
            renderFindRadios();
            return;
        }
        List<Catalog.Game> entries = catalog.availableGames();
        int width = getResources().getConfiguration().screenWidthDp;
        int columns = width >= 840 ? 4 : width >= 560 ? 3 : 2;
        int cardWidth = (width - 24 - (columns - 1) * 8) / columns;
        int height = Math.min(176, Math.max(116, Math.round(cardWidth * .76f)));
        renderGrid(entries.size(), columns, height, index -> {
            Catalog.Game entry = entries.get(index);
            int count = 0;
            for (Catalog.Station station : shownAvailable) {
                if (station.game == entry) count++;
            }
            GameCard card = new GameCard(entry, count);
            visibleGameCards.add(card);
            return card.container;
        });
    }

    private String stationCount(int count) {
        return count + (count == 1 ? " station" : " stations");
    }

    private void gameOptions(Catalog.Game entry) {
        dismissControlHint();
        boolean restore = catalog.gameExcluded(entry);
        new AlertDialog.Builder(this)
                .setTitle(restore ? "Restore " + entry.name + " to playback?" : "Exclude " + entry.name + " from playback?")
                .setMessage(restore ? "Stations you excluded individually will stay excluded."
                        : "All stations in this game will be skipped and removed from Favourites. You can restore the game at any time.")
                .setNegativeButton(restore ? "Keep excluded" : "Cancel", null)
                .setPositiveButton(restore ? "Restore game" : "Exclude game",
                        (dialog, which) -> StationExclusions.setGame(preferences, entry.id, !restore))
                .show();
    }

    private void bindGameOptions(View view, Catalog.Game entry) {
        view.setOnLongClickListener(v -> { gameOptions(entry); return true; });
        if (!catalog.gameExcluded(entry)) return;
        android.graphics.ColorMatrix grey = new android.graphics.ColorMatrix();
        grey.setSaturation(0);
        android.graphics.Paint paint = new android.graphics.Paint();
        paint.setColorFilter(new android.graphics.ColorMatrixColorFilter(grey));
        view.setLayerType(View.LAYER_TYPE_HARDWARE, paint);
        view.setAlpha(.65f);
        view.setContentDescription(entry.name + ", excluded. Tap to restore.");
        view.setOnClickListener(v -> gameOptions(entry));
    }

    private final class GameCard {
        final Catalog.Game entry;
        final FrameLayout container = new FrameLayout(MainActivity.this);
        final LinearLayout playing = horizontal();
        final String description;
        private boolean active;

        GameCard(Catalog.Game entry, int count) {
            this.entry = entry;
            description = entry.name + ", " + stationCount(count);
            container.setBackground(background(GALLERY_PANEL, 14, 0));
            container.setClipToOutline(true);
            int accent = galleryAccent(entry);
            container.addView(Artwork.frostedCover(MainActivity.this, entry),
                    new FrameLayout.LayoutParams(MATCH, MATCH));
            View glass = new View(MainActivity.this);
            glass.setBackground(FrostedCard.game(accent));
            container.addView(glass, new FrameLayout.LayoutParams(MATCH, MATCH));

            ImageView logo = Artwork.image(MainActivity.this, entry.art("logo"));
            FrameLayout.LayoutParams logoSize = new FrameLayout.LayoutParams(MATCH, MATCH);
            logoSize.setMargins(dp(16), dp(26), dp(16), dp(26));
            if (logo.getDrawable() != null) {
                container.addView(logo, logoSize);
            } else {
                TextView title = text(entry.name, 18, WARM_TEXT, true);
                title.setGravity(Gravity.CENTER);
                container.addView(title, logoSize);
            }
            TextView countLabel = text(catalog.gameExcluded(entry) ? "Excluded" : stationCount(count), 12, WARM_MUTED, false);
            FrameLayout.LayoutParams caption = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM | Gravity.START);
            caption.setMarginStart(dp(10));
            caption.bottomMargin = dp(8);
            container.addView(countLabel, caption);

            playing.setBackground(background(0xe5231d1b, 7, 0));
            playing.setPaddingRelative(dp(4), 0, dp(6), 0);
            playing.addView(new RadioGraphic(MainActivity.this, LEVELS, accent, 16),
                    new LinearLayout.LayoutParams(dp(19), MATCH));
            playing.addView(text("Playing", 11, WARM_TEXT, true));
            FrameLayout.LayoutParams indicator = new FrameLayout.LayoutParams(WRAP, dp(24), Gravity.TOP | Gravity.START);
            indicator.setMarginStart(dp(7));
            indicator.topMargin = dp(7);
            container.addView(playing, indicator);
            playing.setVisibility(View.GONE);
            container.setContentDescription(description);
            container.setForeground(withRipple(background(Color.TRANSPARENT, 14, 0x40f9dfcf), 14));
            container.setFocusable(true);
            container.setOnClickListener(ignored -> selectGame(entry));
            bindGameOptions(container, entry);
        }

        void update(Catalog.Station station, boolean isPlaying) {
            boolean selected = isPlaying && station != null && station.game == entry;
            if (active == selected) return;
            active = selected;
            playing.setVisibility(selected ? View.VISIBLE : View.GONE);
            container.setContentDescription(selected ? description + ", playing" : description);
            container.setForeground(withRipple(background(Color.TRANSPARENT, 14,
                    selected ? galleryAccent(entry) : 0x40f9dfcf), 14));
        }
    }

    private void renderFindRadios() {
        RadioDiscovery discovery = catalog.discovery;
        RadioFaceplate material = new RadioFaceplate(this, NowPlayingSkin.MODERN);
        LinearLayout card = vertical();
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        card.setBackground(material.fascia());
        LinearLayout.LayoutParams cardSize = new LinearLayout.LayoutParams(MATCH, WRAP);
        cardSize.bottomMargin = dp(10);
        content.addView(card, cardSize);

        LinearLayout lcd = vertical();
        lcd.setPadding(dp(14), dp(10), dp(14), dp(4));
        lcd.setBackground(material.lcd());
        card.addView(lcd, new LinearLayout.LayoutParams(MATCH, WRAP));
        findRadiosDisplay = text("", 21, material.displayText(), true);
        findRadiosDisplay.setTypeface(material.typeface);
        lcd.addView(findRadiosDisplay);
        findRadiosStatus = text("", 13, material.detailText(), false);
        findRadiosStatus.setPadding(0, dp(3), 0, dp(4));
        lcd.addView(findRadiosStatus);
        findRadiosScale = new StationScale(this, material.detailText(), material.accent());
        lcd.addView(findRadiosScale, new LinearLayout.LayoutParams(MATCH, dp(18)));
        updateFindRadios();

        if (!discovery.scanRequested() || discovery.initialScanComplete()) {
            String label = discovery.scanRequested() ? "Scan again" : "Scan for radios";
            TextView button = text(label, 15, INK, true);
            button.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams buttonSize = new LinearLayout.LayoutParams(MATCH, dp(48));
            buttonSize.topMargin = dp(8);
            card.addView(button, buttonSize);
            clickable(button, label, () -> discovery.requestScan(), ICE, 9, 0);
        }
    }

    private void updateFindRadios() {
        if (findRadiosDisplay == null) return;
        RadioDiscovery discovery = catalog.discovery;
        RadioDiscovery.Progress progress = discovery.scanProgress();
        if (!discovery.scanRequested()) {
            findRadiosDisplay.setText("Find radios");
            findRadiosStatus.setText("Scan for playable recordings of your radio stations.");
        } else if (discovery.initialScanComplete() && shownAvailable.isEmpty()) {
            findRadiosDisplay.setText("No radios found");
            findRadiosStatus.setText(discovery.discoveryStatus());
        } else {
            int count = shownAvailable.size();
            findRadiosDisplay.setText(count == 1 ? "1 radio found" : count + " radios found");
            String advice = discovery.discoveryAdvice();
            findRadiosStatus.setText(progress == null || progress.paused() ? discovery.discoveryStatus()
                    : progress.checked() + " of " + progress.total() + " stations checked"
                    + (advice == null ? "" : "\n" + advice));
        }
        findRadiosScale.position(progress == null ? 0 : progress.checked() / (float) Math.max(1, progress.total()));
    }

    private List<Catalog.Station> stationsForPage(List<Catalog.Station> available) {
        if (browsingGames) return Collections.emptyList();
        List<Catalog.Station> stations = new ArrayList<>();
        for (Catalog.Station station : available) {
            if (browsingFavourites ? favourites.contains(station.id) : station.game == game) {
                stations.add(station);
            }
        }
        return stations;
    }

    private void refreshDiscovery() {
        List<Catalog.Game> games = usesGallery() ? Collections.emptyList() : catalog.availableGames();
        Catalog.Game previousGame = game;
        if (!games.isEmpty() && !games.contains(game)) game = games.get(0);
        List<Catalog.Station> available = catalog.visibleStations(catalog.stations);
        boolean changed = !available.equals(shownAvailable);
        if (previousGame != game || available.isEmpty() || shownAvailable.isEmpty()
                || shownCatalogueRestoring != catalog.discovery.catalogueRestoring()
                || (browsingGames && changed)
                || !stationsForPage(available).equals(shownStations)
                || (findRadiosDisplay != null && catalog.discovery.initialScanComplete())) {
            renderContent(scroll.getScrollY());
        } else {
            shownAvailable = available;
            updateFindRadios();
        }
        if (gamePickerScroll != null && changed) renderGamePicker();
        updateDiscoveryFooters();
        updatePlayback();
    }

    private void showOrderMessage(ShuffleScope mode) {
        dismissControlHint();
        root.removeCallbacks(clearOrderMessage);
        orderMessage = getString(mode.label);
        updateDiscoveryFooters();
        root.postDelayed(clearOrderMessage, 2000);
    }

    private TextView newDiscoveryFooter() {
        TextView footer = text("", 12, ICE, false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(dp(8), dp(5), dp(8), dp(5));
        footer.setBackground(background(SURFACE, 6, 0));
        footer.setVisibility(View.GONE);
        return footer;
    }

    private TextView newPlayerFooter() {
        TextView footer = newDiscoveryFooter();
        // Reserve the same line for scan progress, mode feedback and the idle state.
        footer.setSingleLine();
        footer.setEllipsize(TextUtils.TruncateAt.END);
        footer.setVisibility(View.INVISIBLE);
        return footer;
    }

    private void updateDiscoveryFooters() {
        String progress = catalog.discovery.discoveryProgress();
        String playerStatus = orderMessage != null ? orderMessage : progress;
        String browseStatus = findRadiosDisplay == null ? progress : null;
        updateDiscoveryFooter(discoveryFooter, orderMessage != null ? orderMessage : browseStatus);
        if (expanded != null) updateDiscoveryFooter(expanded.discoveryFooter, playerStatus);
        if (gamePickerFooter != null) {
            gamePickerFooter.setVisibility(progress == null ? View.GONE : View.VISIBLE);
            if (progress != null) gamePickerFooter.setText(progress);
        }
    }

    private void updateDiscoveryFooter(TextView footer, String message) {
        if (footer == null) return;
        footer.setVisibility(message == null ? View.INVISIBLE : View.VISIBLE);
        if (message != null && !message.contentEquals(footer.getText())) footer.setText(message);
    }

    private void renderGame() {
        LinearLayout cover = vertical();
        cover.setClipToOutline(true);
        ImageView screen = Artwork.image(this, game.art("logo"));
        screen.setBackgroundColor(Color.BLACK);
        screen.setPadding(dp(34), dp(16), dp(34), dp(16));
        int heroHeight = getResources().getConfiguration().screenHeightDp < 600 ? 120 : 155;
        cover.addView(screen, new LinearLayout.LayoutParams(MATCH, dp(heroHeight)));
        LinearLayout caption = horizontal();
        caption.setPadding(dp(12), 0, dp(10), 0);
        ImageView badge = Artwork.image(this, game.art("badge"));
        LinearLayout.LayoutParams badgeSize = new LinearLayout.LayoutParams(dp(42), dp(35));
        badgeSize.rightMargin = dp(10);
        caption.addView(badge, badgeSize);
        TextView title = text(game.name, 19, TEXT, true);
        singleLine(title);
        caption.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1));
        caption.addView(text(Integer.toString(game.year), 12, gameAccent(game), true));
        caption.addView(new RadioGraphic(this, DOWN, TEXT, 19),
                new LinearLayout.LayoutParams(dp(30), dp(32)));
        cover.addView(caption, new LinearLayout.LayoutParams(MATCH, dp(49)));
        clickable(cover, "Choose a game. Current game " + game.name, this::showGamePicker,
                SURFACE, 19, LINE);
        cover.setOnLongClickListener(v -> { gameOptions(game); return true; });
        if (catalog.gameExcluded(game)) {
            bindGameOptions(screen, game);
            title.setText(game.name + " · Excluded");
        }
        content.addView(cover, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private final class Tile {
        final Catalog.Station station;
        final boolean gallery = usesGallery();
        final FrameLayout container = new FrameLayout(MainActivity.this);
        final LinearLayout labels = vertical();
        final View playing;
        final FrameLayout card = new FrameLayout(MainActivity.this);
        final FrameLayout heart = new FrameLayout(MainActivity.this);
        boolean active;

        Tile(Catalog.Station station) {
            this.station = station;
            container.setClipToOutline(true);
            String logoPath = station.logo();
            ImageView logo = Artwork.image(MainActivity.this, logoPath);
            if (gallery) {
                container.setBackground(background(GALLERY_PANEL, 15, 0));
                View glass = new View(MainActivity.this);
                glass.setBackground(FrostedCard.station(station.id, Artwork.logo(MainActivity.this, logoPath),
                        galleryAccent(station.game)));
                container.addView(glass, new FrameLayout.LayoutParams(MATCH, MATCH));
            }
            FrameLayout.LayoutParams logoSize = new FrameLayout.LayoutParams(MATCH, MATCH);
            if (gallery) logoSize.setMargins(dp(20), dp(20), dp(20), dp(browsingFavourites ? 38 : 25));
            else logoSize.setMargins(dp(18), dp(11), dp(18), dp(browsingFavourites ? 45 : 34));
            improveLogoContrast(logo, station, 6);
            if (gallery && station.darkLogo) {
                logo.setBackground(glassSurface(8, 0xe8e9ded7, 0xe0bbb5be, 0x60ffffff));
            }
            if (catalog.excluded(station)) {
                android.graphics.ColorMatrix grey = new android.graphics.ColorMatrix();
                grey.setSaturation(0);
                logo.setColorFilter(new android.graphics.ColorMatrixColorFilter(grey));
                logo.setAlpha(.55f);
            }
            card.addView(logo, logoSize);
            labels.setGravity(Gravity.BOTTOM);
            labels.setPadding(dp(11), 0, dp(6), dp(gallery ? 7 : 10));
            if (!gallery) {
                labels.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                        new int[]{0xe4191f2b, 0x00191f2b}));
            }
            TextView name = text(station.name, gallery ? 13 : 15, gallery ? WARM_TEXT : TEXT, true);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(name);
            if (browsingFavourites) {
                TextView gameName = text(station.game.name, 11, gallery ? WARM_MUTED : MUTED, false);
                singleLine(gameName);
                if (gallery) {
                    LinearLayout gameBadge = horizontal();
                    ImageView badge = Artwork.image(MainActivity.this, station.game.art("badge"));
                    LinearLayout.LayoutParams badgeSize = new LinearLayout.LayoutParams(dp(16), dp(14));
                    badgeSize.setMarginEnd(dp(5));
                    gameBadge.addView(badge, badgeSize);
                    gameBadge.addView(gameName, new LinearLayout.LayoutParams(0, WRAP, 1));
                    labels.addView(gameBadge, new LinearLayout.LayoutParams(MATCH, WRAP));
                } else {
                    labels.addView(gameName);
                }
            }
            card.addView(labels, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM));
            clickable(card, stationDescription(), () -> selectStation(station, card), 0, 15, 0);
            card.setOnLongClickListener(view -> {
                showRecordingPicker(station, browsingFavourites);
                return true;
            });
            container.addView(card, new FrameLayout.LayoutParams(MATCH, MATCH));
            FrameLayout.LayoutParams heartParams = new FrameLayout.LayoutParams(dp(48), dp(48),
                    Gravity.TOP | Gravity.END);
            container.addView(heart, heartParams);
            if (catalog.excluded(station)) {
                TextView excluded = text("Excluded", 11, TEXT, true);
                excluded.setPadding(dp(7), dp(3), dp(7), dp(3));
                excluded.setBackground(background(0xdc232323, 8, 0));
                FrameLayout.LayoutParams badge = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.END);
                badge.setMargins(0, dp(7), dp(7), 0);
                container.addView(excluded, badge);
                heart.setVisibility(View.GONE);
            } else updateHeart(heart, station);
            if (gallery) {
                playing = new RadioGraphic(MainActivity.this, LEVELS, galleryAccent(station.game), 19);
            } else {
                TextView tag = text("PLAYING", 9, ICE, true);
                tag.setLetterSpacing(.07f);
                tag.setPadding(dp(6), dp(4), dp(6), dp(4));
                tag.setBackground(background(INK, 7, 0));
                playing = tag;
            }
            playing.setVisibility(View.GONE);
            int indicatorSize = gallery ? dp(25) : WRAP;
            var playingParams = new FrameLayout.LayoutParams(indicatorSize, indicatorSize, Gravity.TOP | Gravity.START);
            playingParams.setMargins(dp(7), dp(8), 0, 0);
            container.addView(playing, playingParams);
            updateBackground(false);
        }

        void update(Catalog.Station current, boolean isPlaying) {
            boolean selected = current == station;
            if (active != selected) {
                active = selected;
                updateBackground(selected);
            }
            int visibility = selected && isPlaying ? View.VISIBLE : View.GONE;
            if (playing.getVisibility() != visibility) {
                playing.setVisibility(visibility);
                if (gallery) card.setContentDescription(stationDescription()
                        + (visibility == View.VISIBLE ? ", playing" : ""));
            }
        }

        private String stationDescription() {
            if (catalog.excluded(station)) return station.name + ", excluded. Tap to restore.";
            return gallery && browsingFavourites ? station.name + ", " + station.game.name : station.name;
        }

        private void updateBackground(boolean selected) {
            if (gallery) {
                container.setForeground(background(Color.TRANSPARENT, 15,
                        selected ? galleryAccent(station.game) : 0x45f1ddd5));
                return;
            }
            int start = (int) new ArgbEvaluator().evaluate(.12f, SURFACE, gameAccent(station.game));
            GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{start, SURFACE});
            fill.setCornerRadius(dp(15));
            fill.setStroke(dp(1), selected ? 0xff7b9ecb : LINE);
            container.setBackground(fill);
        }
    }

    private void updateHeart(FrameLayout target, Catalog.Station station) {
        boolean saved = favourites.contains(station.id);
        target.removeAllViews();
        boolean gallery = usesGallery();
        int color = gallery ? saved ? galleryAccent(station.game) : WARM_MUTED : saved ? ICE : TEXT;
        RadioGraphic icon = new RadioGraphic(this, saved ? HEART_FILLED : HEART, color, 18);
        if (!gallery) icon.setBackground(glassSurface(18, 0xb13b4962, 0xcd1b2434, 0x40c9defc));
        target.addView(icon, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
        clickable(target, favouriteDescription(station, saved), () -> toggleFavourite(station), 0, 24, 0);
    }

    private String favouriteDescription(Catalog.Station station, boolean saved) {
        return (saved ? "Remove favourite: " : "Add favourite: ") + station.name;
    }

    private void toggleFavourite(Catalog.Station station) {
        RadioService.toggleFavourite(preferences, station.id);
    }

    private void refreshFavourites() {
        Set<String> saved = preferences.getStringSet(RadioService.FAVOURITES_KEY, java.util.Collections.emptySet());
        if (favourites.equals(saved)) return;
        Set<String> previous = favourites;
        favourites = new HashSet<>(saved);
        if (browsingFavourites) renderContent(scroll.getScrollY());
        else for (Tile tile : visibleTiles) {
            if (previous.contains(tile.station.id) != favourites.contains(tile.station.id)) updateHeart(tile.heart, tile.station);
        }
        updatePlayback();
    }

    private final class Controls {
        final LinearLayout container = vertical();
        final FrameLayout play = new FrameLayout(MainActivity.this);
        final TextView name = text("", 16, TEXT, true);
        final TextView status = text("", 12, MUTED, false);
        final FrameLayout artwork = new FrameLayout(MainActivity.this);
        final FrameLayout favourite = new FrameLayout(MainActivity.this);
        final TextView gameLabel = text("", 12, ICE, true);
        final boolean full;
        private final boolean galleryMini;
        private final NowPlayingSkin skin;
        private final BackgroundMode backgroundMode = BackgroundMode.selected(preferences);
        private final StationPicker picker;
        private final RadioFaceplate faceplate;
        private final SynthpopRadioSkin synthpop;
        private FrameLayout backdrop;
        private FrameLayout glassBackdrop;
        private TextView discoveryFooter;
        private Artwork.TuningGrain grain;
        private TuningDial dial;
        private StationScale tuningScale;
        private RadioGraphic favouriteIcon;
        private boolean favouriteSaved;
        private int pickerColor;
        private View[] pickerKeys;
        private RadioGraphic playIcon;
        private ShuffleButton shuffleButton;
        Catalog.Station lastStation;

        Controls(boolean full) {
            this.full = full;
            galleryMini = !full && usesGallery();
            skin = full ? NowPlayingSkin.selected(preferences) : NowPlayingSkin.MODERN;
            picker = skin == NowPlayingSkin.WHEEL || skin == NowPlayingSkin.CAROUSEL
                    ? new StationPicker(MainActivity.this, skin == NowPlayingSkin.WHEEL,
                            station -> tune(station, preferences.getBoolean(RadioService.FAVOURITES_PLAYBACK, false)),
                            MainActivity.this::step, station -> showRecordingPicker(station,
                                    preferences.getBoolean(RadioService.FAVOURITES_PLAYBACK, false))) : null;
            faceplate = full && picker == null ? new RadioFaceplate(MainActivity.this, skin) : null;
            synthpop = skin == NowPlayingSkin.SYNTHPOP ? new SynthpopRadioSkin(MainActivity.this) : null;
            if (picker == null) {
                if (full) makeFull(); else makeMini();
            }
            play.setOnLongClickListener(view -> {
                showRecordingPicker(currentStation(), preferences.getBoolean(RadioService.FAVOURITES_PLAYBACK, false));
                return true;
            });
        }

        private void makeMini() {
            container.setGravity(Gravity.CENTER_VERTICAL);
            container.setPadding(dp(9), 0, dp(3), 0);
            container.setBackground(galleryMini ? glassSurface(13, 0xff332b28, 0xff24201f, GALLERY_EDGE)
                    : glassSurface(13, 0xff333c49, 0xff181c23, 0x849baabb));
            if (galleryMini) {
                name.setTextColor(WARM_TEXT);
                status.setTextColor(WARM_MUTED);
            }
            LinearLayout row = horizontal();
            LinearLayout open = horizontal();
            LinearLayout.LayoutParams art = new LinearLayout.LayoutParams(dp(43), dp(43));
            art.rightMargin = dp(10);
            open.addView(artwork, art);
            LinearLayout words = vertical();
            singleLine(name);
            singleLine(status);
            status.setPadding(0, dp(3), 0, 0);
            words.addView(name);
            words.addView(status);
            open.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1));
            if (!galleryMini) open.addView(new RadioGraphic(MainActivity.this, UP, MUTED, 15),
                    new LinearLayout.LayoutParams(dp(28), dp(32)));
            clickable(open, "Open now playing", MainActivity.this::showNowPlaying, 0, 12, 0);
            row.addView(open, new LinearLayout.LayoutParams(0, dp(56), 1));
            shuffleButton = new ShuffleButton(new RadioGraphic(MainActivity.this, SHUFFLE,
                    galleryMini ? WARM_TEXT : ICE, 22), MATCH, 0, 18, 0);
            row.addView(shuffleButton, new LinearLayout.LayoutParams(dp(44), dp(52)));
            row.addView(play, new LinearLayout.LayoutParams(dp(49), dp(52)));
            row.addView(iconButton(NEXT, galleryMini ? WARM_TEXT : ICE, "Next station", () -> step(true), 0, 22),
                    new LinearLayout.LayoutParams(dp(48), dp(52)));
            container.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
        }

        private void makeFull() {
            container.setPadding(dp(10), dp(10), dp(10), dp(10));
            container.setBackground(faceplate.fascia());

            LinearLayout display = vertical();
            display.setPadding(dp(6), dp(5), dp(6), dp(3));
            display.setBackground(faceplate.lcd());
            display.addView(fullDisplay(), new LinearLayout.LayoutParams(MATCH, WRAP));
            tuningScale = new StationScale(MainActivity.this, faceplate.detailText(), faceplate.accent());
            display.addView(tuningScale, new LinearLayout.LayoutParams(MATCH, dp(19)));
            container.addView(display, new LinearLayout.LayoutParams(MATCH, WRAP));

            LinearLayout transport = horizontal();
            transport.setPadding(dp(7), 0, dp(7), 0);
            transport.setGravity(Gravity.CENTER_VERTICAL);
            transport.setBackground(faceplate.transport());
            transport.addView(radioKey(PREVIOUS, "Previous station", () -> step(false), 23),
                    new LinearLayout.LayoutParams(0, dp(51), 1));

            dial = new TuningDial(MainActivity.this, faceplate);
            play.addView(dial, new FrameLayout.LayoutParams(MATCH, MATCH));
            clickable(play, "Play", () -> togglePlayback(play), 0, 45, 0);
            int diameter = faceplate.skin == NowPlayingSkin.MODERN ? 80 : 88;
            LinearLayout.LayoutParams dialSize = new LinearLayout.LayoutParams(dp(diameter), dp(diameter));
            dialSize.setMargins(dp(10), 0, dp(10), 0);
            transport.addView(play, dialSize);

            transport.addView(radioKey(NEXT, "Next station", () -> step(true), 23),
                    new LinearLayout.LayoutParams(0, dp(51), 1));
            LinearLayout.LayoutParams transportSize = new LinearLayout.LayoutParams(MATCH, dp(96));
            transportSize.topMargin = dp(6);
            container.addView(transport, transportSize);

            LinearLayout presets = horizontal();
            setRadioKey(favourite, "Favourite", () -> toggleFavourite(lastStation));
            shuffleButton = new ShuffleButton(new RadioGraphic(MainActivity.this, SHUFFLE, keyTextColor(), 23),
                    MATCH, 0, 14, 0);
            shuffleButton.setBackground(new RippleDrawable(ColorStateList.valueOf(
                    (faceplate.accent() & 0x00ffffff) | 0x42000000), faceplate.key(), null));
            presets.addView(favourite, new LinearLayout.LayoutParams(0, MATCH, 1));
            LinearLayout.LayoutParams orderSize = new LinearLayout.LayoutParams(0, MATCH, 1);
            orderSize.setMargins(dp(6), 0, dp(6), 0);
            presets.addView(shuffleButton, orderSize);
            presets.addView(radioKey(SETTINGS, "Settings", MainActivity.this::showRadioSettings, 22),
                    new LinearLayout.LayoutParams(0, MATCH, 1));
            LinearLayout.LayoutParams presetSize = new LinearLayout.LayoutParams(MATCH, dp(48));
            presetSize.topMargin = dp(6);
            container.addView(presets, presetSize);
        }

        private LinearLayout fullDisplay() {
            LinearLayout display = horizontal();
            display.setGravity(Gravity.CENTER_VERTICAL);
            display.setPadding(dp(8), dp(5), dp(8), 0);
            display.setMinimumHeight(dp(68));
            LinearLayout.LayoutParams art = new LinearLayout.LayoutParams(dp(52), dp(52));
            art.rightMargin = dp(11);
            display.addView(artwork, art);

            LinearLayout labels = vertical();
            name.setTextSize(23);
            name.setTypeface(faceplate.typeface);
            name.setTextColor(faceplate.displayText());
            singleLine(name);
            labels.addView(name);

            gameLabel.setTextSize(13);
            gameLabel.setTypeface(faceplate.typeface);
            gameLabel.setTextColor(faceplate.detailText());
            singleLine(gameLabel);
            labels.addView(gameLabel);

            status.setTextSize(12);
            status.setTypeface(faceplate.typeface);
            status.setTextColor(faceplate.detailText());
            singleLine(status);
            labels.addView(status);
            display.addView(labels, new LinearLayout.LayoutParams(0, WRAP, 1));
            return display;
        }

        private FrameLayout widthLimitedFrame(int maxWidth) {
            int limit = dp(maxWidth);
            return new FrameLayout(MainActivity.this) {
                @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    if (MeasureSpec.getSize(widthMeasureSpec) > limit) {
                        widthMeasureSpec = MeasureSpec.makeMeasureSpec(limit, MeasureSpec.EXACTLY);
                    }
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                }
            };
        }

        private void installPicker(FrameLayout overlay) {
            boolean wheel = skin == NowPlayingSkin.WHEEL;
            int fill = wheel ? 0xe00c0e13 : 0xe0201035;
            int edge = 0;
            LinearLayout layout = vertical();
            layout.setGravity(Gravity.CENTER_HORIZONTAL);
            layout.addView(picker, new LinearLayout.LayoutParams(MATCH, 0, 1));
            LinearLayout row = horizontal();
            shuffleButton = new ShuffleButton(new RadioGraphic(MainActivity.this, SHUFFLE, TEXT, 19),
                    MATCH, fill, 14, edge);
            clickable(play, "Play", () -> togglePlayback(play), fill, 14, edge);
            clickable(favourite, "Favourite", () -> toggleFavourite(lastStation), fill, 14, edge);
            pickerKeys = new View[]{shuffleButton,
                    iconButton(PREVIOUS, TEXT, "Previous station", () -> step(false), fill, 14),
                    play, iconButton(NEXT, TEXT, "Next station", () -> step(true), fill, 14),
                    favourite, iconButton(SETTINGS, TEXT, "Settings", MainActivity.this::showRadioSettings, fill, 14)};
            for (View button : pickerKeys) {
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, MATCH, button == play ? 1.4f : 1);
                size.setMargins(dp(2.5f), 0, dp(2.5f), 0);
                row.addView(button, size);
            }
            FrameLayout dock = widthLimitedFrame(520);
            dock.addView(row, new FrameLayout.LayoutParams(MATCH, MATCH));
            LinearLayout.LayoutParams controls = new LinearLayout.LayoutParams(MATCH, dp(52));
            controls.setMargins(dp(14), 0, dp(14), 0);
            layout.addView(dock, controls);
            discoveryFooter = newPlayerFooter();
            layout.addView(discoveryFooter, new LinearLayout.LayoutParams(WRAP, WRAP));
            overlay.addView(layout, new FrameLayout.LayoutParams(MATCH, MATCH));
        }

        private FrameLayout fullScreen() {
            FrameLayout scene = new FrameLayout(MainActivity.this);
            scene.setBackgroundColor(synthpop == null ? Color.BLACK : SynthpopRadioSkin.SKY);
            backdrop = new FrameLayout(MainActivity.this);
            scene.addView(backdrop, new FrameLayout.LayoutParams(MATCH, MATCH));
            grain = new Artwork.TuningGrain(MainActivity.this);
            scene.addView(grain, new FrameLayout.LayoutParams(MATCH, MATCH));

            FrameLayout overlay = new FrameLayout(MainActivity.this);
            scene.addView(overlay, new FrameLayout.LayoutParams(MATCH, MATCH));
            // Legacy immersive dialogs can report zero insets for transient bars.
            WindowInsets host = Build.VERSION.SDK_INT < 30 ? root.getRootWindowInsets() : null;
            int hostLeft = host == null ? 0 : Math.max(host.getStableInsetLeft(), host.getSystemWindowInsetLeft());
            int hostTop = host == null ? 0 : Math.max(host.getStableInsetTop(), host.getSystemWindowInsetTop());
            int hostRight = host == null ? 0 : Math.max(host.getStableInsetRight(), host.getSystemWindowInsetRight());
            int hostBottom = host == null ? 0 : Math.max(host.getStableInsetBottom(), host.getSystemWindowInsetBottom());
            int inset = picker == null ? dp(16) : 0;
            overlay.setPadding(inset + hostLeft, dp(12) + hostTop,
                    inset + hostRight, dp(16) + hostBottom);
            overlay.setOnApplyWindowInsetsListener((view, insets) -> {
                int left, top, right, bottom;
                if (Build.VERSION.SDK_INT >= 30) {
                    var safe = insets.getInsetsIgnoringVisibility(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    left = safe.left;
                    top = safe.top;
                    right = safe.right;
                    bottom = safe.bottom;
                } else {
                    left = insets.getStableInsetLeft();
                    top = insets.getStableInsetTop();
                    right = insets.getStableInsetRight();
                    bottom = insets.getStableInsetBottom();
                }
                if (Build.VERSION.SDK_INT >= 28 && Build.VERSION.SDK_INT < 30
                        && insets.getDisplayCutout() != null) {
                    var cutout = insets.getDisplayCutout();
                    left = Math.max(left, cutout.getSafeInsetLeft());
                    top = Math.max(top, cutout.getSafeInsetTop());
                    right = Math.max(right, cutout.getSafeInsetRight());
                    bottom = Math.max(bottom, cutout.getSafeInsetBottom());
                }
                view.setPadding(inset + Math.max(left, hostLeft), dp(12) + Math.max(top, hostTop),
                        inset + Math.max(right, hostRight), dp(16) + Math.max(bottom, hostBottom));
                return insets;
            });

            if (picker != null) {
                installPicker(overlay);
                return scene;
            }
            FrameLayout dock = widthLimitedFrame(520);
            dock.setBackground(background(0xb90c1118, 17, 0));
            dock.setClipToOutline(true);
            glassBackdrop = new FrameLayout(MainActivity.this);
            FrameLayout.LayoutParams blurSize = new FrameLayout.LayoutParams(MATCH, 0);
            dock.addView(glassBackdrop, blurSize);
            dock.addView(container, new FrameLayout.LayoutParams(MATCH, WRAP));
            container.addOnLayoutChangeListener((view, left, top, right, bottom,
                    oldLeft, oldTop, oldRight, oldBottom) -> {
                int height = bottom - top;
                if (blurSize.height != height) {
                    blurSize.height = height;
                    glassBackdrop.setLayoutParams(blurSize);
                }
            });
            var dockPosition = new FrameLayout.LayoutParams(MATCH, WRAP,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            LinearLayout bottom = vertical();
            bottom.setGravity(Gravity.CENTER_HORIZONTAL);
            bottom.addView(dock, new LinearLayout.LayoutParams(MATCH, WRAP));
            discoveryFooter = newPlayerFooter();
            bottom.addView(discoveryFooter, new LinearLayout.LayoutParams(WRAP, WRAP));
            overlay.addView(bottom, dockPosition);
            return scene;
        }

        private FrameLayout radioKey(RadioGraphic.Icon icon, String description, Runnable action, int size) {
            FrameLayout button = new FrameLayout(MainActivity.this);
            button.addView(new RadioGraphic(MainActivity.this, icon, keyTextColor(), size),
                    new FrameLayout.LayoutParams(MATCH, MATCH));
            setRadioKey(button, description, action);
            return button;
        }

        private void setRadioKey(FrameLayout button, String description, Runnable action) {
            int ripple = (faceplate.accent() & 0x00ffffff) | 0x42000000;
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple),
                    faceplate.key(), null));
            button.setContentDescription(description);
            button.setFocusable(true);
            button.setOnClickListener(ignored -> action.run());
        }

        private int keyTextColor() { return picker == null ? faceplate.keyText() : 0xffedf4ff; }

        private void updateFavouriteKey(Catalog.Station station) {
            boolean saved = favourites.contains(station.id);
            if (favouriteIcon == null || favouriteSaved != saved) {
                if (favouriteIcon != null) favourite.removeView(favouriteIcon);
                int savedColor = picker != null ? pickerColor
                        : synthpop != null ? SynthpopRadioSkin.KEY_ACTIVE : faceplate.accent();
                favouriteIcon = new RadioGraphic(MainActivity.this, saved ? HEART_FILLED : HEART,
                        saved ? savedColor : keyTextColor(), 20);
                favourite.addView(favouriteIcon, new FrameLayout.LayoutParams(MATCH, MATCH));
                favouriteSaved = saved;
            }
            favourite.setContentDescription(favouriteDescription(station, saved));
        }

        private void turnDial(int direction, boolean scanning, Catalog.Station previous) {
            if (picker != null) {
                if (scanning && skin == NowPlayingSkin.WHEEL) {
                    picker.spin(previous, Collections.emptyList(), direction);
                } else if (scanning) {
                    ShuffleScope scope = shuffleScope();
                    List<Catalog.Station> candidates = new ArrayList<>(shownAvailable);
                    candidates.removeIf(entry -> catalog.excluded(entry)
                            || (scope == ShuffleScope.GAME && entry.game != lastStation.game)
                            || (scope == ShuffleScope.FAVOURITES && !favourites.contains(entry.id)));
                    picker.spin(previous, candidates, direction);
                }
                return;
            }
            dial.turn(direction, scanning);
            tuningScale.tune(lastStation, true, scanning);
            grain.flash(scanning ? TuningSound.SHUFFLE_MS : TuningSound.STEP_MS);
        }

        void update(Catalog.Station station, boolean requested, String subtitle) {
            if (picker != null) {
                if (lastStation == null || lastStation.game != station.game) showGameArtwork(station.game);
                int color = galleryAccent(station.game);
                if (pickerColor != color) {
                    pickerColor = color;
                    // Two consecutive favourites may have different game colours.
                    favourite.removeAllViews();
                    favouriteIcon = null;
                    int fill = skin == NowPlayingSkin.WHEEL ? 0xe00c0e13 : 0xe0201035;
                    int edge = (color & 0xffffff) | 0xaa000000;
                    for (View key : pickerKeys) key.setBackground(withRipple(background(fill, 14, edge), 14));
                }
                lastStation = station;
                boolean savedOnly = preferences.getBoolean(RadioService.FAVOURITES_PLAYBACK, false)
                        && !favourites.isEmpty();
                List<Catalog.Station> pool = new ArrayList<>();
                for (Catalog.Station entry : savedOnly ? catalog.stations : station.game.stations) {
                    if (entry == station || ((!savedOnly || favourites.contains(entry.id))
                            && shownAvailable.contains(entry) && !catalog.excluded(entry))) pool.add(entry);
                }
                boolean live = controller != null && controller.isPlaying() && pendingTune == null
                        && tuneStatus() == 0;
                String state = live ? "ON AIR" : subtitle.equals(station.game.name)
                        ? requested ? "Tuning in…" : "Paused" : subtitle;
                picker.show(station, pool, state);
            } else if (lastStation != station) {
                artwork.removeAllViews();
                artwork.setBackground(glassSurface(full ? 7 : 12, 0xff34435c, 0xff242e41, 0x4daec3e5));
                artwork.setClipToOutline(true);
                if (galleryMini) artwork.setBackground(background(CHARCOAL, 9, GALLERY_EDGE));
                if (full && faceplate.skin == NowPlayingSkin.RETRO) {
                    artwork.setBackground(glassSurface(4, 0xff263820, 0xff111c13, 0xff71845b));
                }
                if (synthpop != null) artwork.setBackground(synthpop.logoWell());
                if (full && lastStation == null) tuningScale.tune(station, false, false);
                if (full && (lastStation == null || lastStation.game != station.game)) showGameArtwork(station.game);
                ImageView logo = Artwork.image(MainActivity.this,
                        galleryMini ? station.game.art("badge") : station.logo());
                if (!galleryMini) improveLogoContrast(logo, station, full ? 6 : 3);
                int side = dp(synthpop != null ? 42 : full ? 48 : 37);
                if (synthpop != null && station.darkLogo) logo.setBackground(background(0xffc5cddb, 21, 0));
                artwork.addView(logo, new FrameLayout.LayoutParams(side, side, Gravity.CENTER));
                name.setText(station.name);
                gameLabel.setText(station.game.name);
                lastStation = station;
            }
            if (full) updateFavouriteKey(station);
            status.setText(subtitle);
            status.setVisibility(full && subtitle.equals(station.game.name) ? View.GONE : View.VISIBLE);
            String description = requested ? "Pause" : "Play";
            RadioGraphic.Icon icon = requested ? PAUSE : PLAY;
            if (playIcon == null || !description.contentEquals(play.getContentDescription())) {
                if (playIcon != null) play.removeView(playIcon);
                playIcon = new RadioGraphic(MainActivity.this, icon,
                        dial != null ? faceplate.accent() : full ? keyTextColor() : galleryMini ? WARM_TEXT : INK,
                        dial != null ? 25 : full || galleryMini ? 24 : 19);
                if (full) {
                    if (dial != null) {
                        playIcon.setBackground(background(skin == NowPlayingSkin.SYNTHPOP
                                ? 0xff3d132a : 0xff242223, 25, 0x668d8272));
                        play.addView(playIcon, new FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER));
                    } else play.addView(playIcon, new FrameLayout.LayoutParams(MATCH, MATCH));
                    play.setContentDescription(description);
                } else {
                    if (!galleryMini) playIcon.setBackground(glassSurface(15, 0xfff0f6ff, 0xffa2bde3, 0xe5edf6ff));
                    play.addView(playIcon, new FrameLayout.LayoutParams(dp(42), dp(39), Gravity.CENTER));
                    clickable(play, description, () -> togglePlayback(play), 0, 17, 0);
                }
            }
        }

        private Artwork.Slideshow pickerSlideshow;

        private void showGameArtwork(Catalog.Game game) {
            if (picker != null) {
                if (pickerSlideshow != null) {
                    pickerSlideshow.switchGame(game);
                    return;
                }
                boolean wheel = skin == NowPlayingSkin.WHEEL;
                pickerSlideshow = Artwork.Slideshow.forPicker(MainActivity.this, game, backgroundMode);
                backdrop.addView(pickerSlideshow, new FrameLayout.LayoutParams(MATCH, MATCH));
                backdrop.setForeground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        wheel ? new int[]{0xb7101014, 0xb8121116, 0xf3090a0f}
                              : new int[]{0x94753874, 0x81672a5d, 0xcd422536}));
                return;
            }
            backdrop.removeAllViews();
            if (synthpop != null) {
                backdrop.addView(synthpop.backdrop(), new FrameLayout.LayoutParams(MATCH, MATCH));
            }
            Artwork.Slideshow slideshow = new Artwork.Slideshow(MainActivity.this, game, synthpop == null, backgroundMode);
            backdrop.addView(slideshow, new FrameLayout.LayoutParams(MATCH, MATCH));
            if (faceplate.skin == NowPlayingSkin.MODERN) {
                glassBackdrop.removeAllViews();
                glassBackdrop.addView(slideshow.glassBackdrop(), new FrameLayout.LayoutParams(MATCH, MATCH));
            }
        }
    }

    private void showGamePicker() {
        LinearLayout sheet = vertical();
        LinearLayout heading = horizontal();
        heading.addView(text("Choose a game", 24, TEXT, true),
                new LinearLayout.LayoutParams(0, WRAP, 1));
        heading.addView(gameSortButton(true), new LinearLayout.LayoutParams(dp(48), dp(48)));
        heading.addView(iconButton(CLOSE, TEXT, "Close game picker", () -> openDialog.dismiss(), 0, 22),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        sheet.addView(heading);
        gamePickerScroll = new ScrollView(this);
        gamePickerScroll.addView(vertical(), new ScrollView.LayoutParams(MATCH, WRAP));
        int height = Math.min(530, Math.max(138, getResources().getConfiguration().screenHeightDp - 150));
        sheet.addView(gamePickerScroll, new LinearLayout.LayoutParams(MATCH, dp(height)));
        gamePickerFooter = newDiscoveryFooter();
        sheet.addView(gamePickerFooter, new LinearLayout.LayoutParams(MATCH, WRAP));
        renderGamePicker();
        updateDiscoveryFooters();
        showSheet(sheet);
    }

    private void renderGamePicker() {
        renderGamePicker(gamePickerScroll.getScrollY());
    }

    private void renderGamePicker(int position) {
        ScrollView picker = gamePickerScroll;
        LinearLayout list = (LinearLayout) picker.getChildAt(0);
        list.removeAllViews();
        for (Catalog.Game entry : catalog.availableGames()) {
            LinearLayout row = horizontal();
            row.setPadding(dp(10), dp(6), dp(10), dp(6));
            FrameLayout art = new FrameLayout(this);
            art.setBackground(background(SURFACE, 9, LINE));
            art.setClipToOutline(true);
            ImageView badge = Artwork.image(this, entry.art("badge"));
            badge.setPadding(dp(3), dp(3), dp(3), dp(3));
            art.addView(badge,
                    new FrameLayout.LayoutParams(MATCH, MATCH));
            LinearLayout.LayoutParams artMargin = new LinearLayout.LayoutParams(dp(40), dp(40));
            artMargin.rightMargin = dp(12);
            row.addView(art, artMargin);
            LinearLayout words = vertical();
            words.addView(text(entry.name, 16, TEXT, true));
            words.addView(text(catalog.gameExcluded(entry) ? "Excluded" : entry.year + "  ·  " + catalog.visibleStations(entry.stations).size() + " stations", 12, MUTED, false));
            row.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1));
            if (entry == game) {
                row.addView(new RadioGraphic(this, CHECK, ICE, 20),
                        new LinearLayout.LayoutParams(dp(34), dp(30)));
            }
            row.setSelected(entry == game);
            clickable(row, entry.name, () -> {
                openDialog.dismiss();
                if (entry != game) selectGame(entry);
                updatePlayback();
            }, entry == game ? RAISED : 0, 12, 0);
            bindGameOptions(row, entry);
            list.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
        }
        picker.post(() -> picker.scrollTo(0, position));
    }

    private void selectGame(Catalog.Game selected) {
        if (usesGallery()) rememberGalleryScroll();
        if (!usesGallery() || game != selected) browseScroll = 0;
        game = selected;
        browsingFavourites = false;
        browsingGames = false;
        preferences.edit().putString("game", selected.id).apply();
        renderTabs();
        renderContent(usesGallery() ? galleryScroll() : 0);
        if (usesGallery()) updatePlayback();
    }

    private ShuffleScope shuffleScope() {
        return ShuffleScope.selected(preferences);
    }

    private void updateShuffleIndicators() {
        if (headerShuffle != null) headerShuffle.refresh();
        if (mini != null) mini.shuffleButton.refresh();
        if (expanded != null) expanded.shuffleButton.refresh();
    }

    private AlertDialog showSettingsChoice(AlertDialog.Builder builder) {
        if (settingsChoiceDialog != null) return null;
        settingsChoiceDialog = builder.create();
        settingsChoiceDialog.setOnDismissListener(ignored -> settingsChoiceDialog = null);
        settingsChoiceDialog.show();
        return settingsChoiceDialog;
    }

    private CheckBox reminderCheckbox(String preferenceKey) {
        CheckBox checkbox = new CheckBox(this);
        checkbox.setText(R.string.source_disable_hints);
        checkbox.setChecked(preferences.getBoolean(preferenceKey, false));
        checkbox.setOnCheckedChangeListener((button, checked) ->
                preferences.edit().putBoolean(preferenceKey, checked).apply());
        return checkbox;
    }

    private void dismissControlHint() {
        if (controlHint != null) controlHint.dismiss();
    }

    private void showSourceHint(View anchor) {
        if (!preferences.getBoolean(SOURCE_HINT_DISABLED, false)) {
            showControlHint(anchor, getString(R.string.source_hold_hint));
        }
    }

    private boolean showControlHint(View anchor, String message) {
        if (!anchor.isShown() || !anchor.isAttachedToWindow() || isFinishing()) return false;
        if (controlHint != null && hintAnchor == anchor && message.equals(hintMessage)) return true;
        dismissControlHint();

        Rect frame = new Rect();
        anchor.getWindowVisibleDisplayFrame(frame);
        int margin = dp(8);
        int maxWidth = Math.min(dp(246), frame.width() - margin * 2);
        if (maxWidth <= 0) return false;

        TextView label = text(message, 13, TEXT, true);
        label.setPadding(dp(13), dp(10), 0, dp(10));
        LinearLayout hintBody = horizontal();
        hintBody.setGravity(Gravity.TOP);
        hintBody.setBackground(background(RAISED, 10, 0));
        hintBody.addView(label, new LinearLayout.LayoutParams(0, WRAP, 1f));
        hintBody.addView(iconButton(CLOSE, MUTED, getString(R.string.source_close_hint),
                this::dismissControlHint, 0, 10), new LinearLayout.LayoutParams(dp(48), dp(48)));
        hintBody.setOnLongClickListener(view -> {
            dismissControlHint();
            return true;
        });
        hintBody.measure(View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int width = hintBody.getMeasuredWidth();
        int tipWidth = dp(14);
        int tipHeight = dp(7);
        int gap = dp(4);
        int height = hintBody.getMeasuredHeight() + tipHeight;

        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int centre = location[0] + anchor.getWidth() / 2;
        int left = Math.max(frame.left + margin, Math.min(centre - width / 2, frame.right - margin - width));
        int spaceAbove = location[1] - frame.top;
        int spaceBelow = frame.bottom - location[1] - anchor.getHeight();
        boolean above = spaceAbove >= height + gap || spaceAbove > spaceBelow;

        View tip = new View(this) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path shape = new Path();

            @Override protected void onDraw(Canvas canvas) {
                paint.setColor(RAISED);
                shape.rewind();
                shape.moveTo(0, above ? 0 : getHeight());
                shape.lineTo(getWidth(), above ? 0 : getHeight());
                shape.lineTo(getWidth() / 2f, above ? getHeight() : 0);
                shape.close();
                canvas.drawPath(shape, paint);
            }
        };
        LinearLayout bubble = vertical();
        LinearLayout.LayoutParams tipPosition = new LinearLayout.LayoutParams(tipWidth, tipHeight);
        tipPosition.leftMargin = Math.max(dp(8), Math.min(centre - left - tipWidth / 2, width - tipWidth - dp(8)));
        if (!above) bubble.addView(tip, tipPosition);
        bubble.addView(hintBody, new LinearLayout.LayoutParams(MATCH, WRAP));
        if (above) bubble.addView(tip, tipPosition);

        PopupWindow popup = new PopupWindow(bubble, width, height, false);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(dp(4));
        android.view.ViewTreeObserver observer = anchor.getViewTreeObserver();
        Rect visible = new Rect();
        int[] current = new int[2];
        android.view.ViewTreeObserver.OnPreDrawListener follow = () -> {
            if (!anchor.isAttachedToWindow() || !anchor.isShown()) {
                popup.dismiss();
                return true;
            }
            boolean onScreen = anchor.getLocalVisibleRect(visible)
                    && visible.contains(anchor.getWidth() / 2, anchor.getHeight() / 2);
            anchor.getLocationOnScreen(current);
            int y = above ? current[1] - height - gap : current[1] + anchor.getHeight() + gap;
            boolean flip = above ? y < frame.top : y + height > frame.bottom;
            if (onScreen && flip && (above ? current[1] + anchor.getHeight() + gap + height <= frame.bottom
                    : current[1] - gap - height >= frame.top)) {
                popup.dismiss();
                if (anchor.isAttachedToWindow()) showControlHint(anchor, message);
                return true;
            }
            popup.setTouchable(onScreen);
            bubble.setVisibility(onScreen ? View.VISIBLE : View.INVISIBLE);
            popup.update(left + current[0] - location[0], y, width, height);
            return true;
        };
        View.OnAttachStateChangeListener attachment = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) { popup.dismiss(); }
        };
        popup.setOnDismissListener(() -> {
            anchor.removeOnAttachStateChangeListener(attachment);
            if (observer.isAlive()) observer.removeOnPreDrawListener(follow);
            if (controlHint == popup) {
                controlHint = null;
                hintAnchor = null;
                hintMessage = null;
            }
        });
        try {
            int y = above ? location[1] - height - gap : location[1] + anchor.getHeight() + gap;
            popup.showAtLocation(anchor, Gravity.TOP | Gravity.LEFT, left, y);
        } catch (WindowManager.BadTokenException ignored) {
            // The anchor can lose its window during a screen transition.
            return false;
        }
        if (!popup.isShowing()) return false;
        anchor.addOnAttachStateChangeListener(attachment);
        observer.addOnPreDrawListener(follow);
        controlHint = popup;
        hintAnchor = anchor;
        hintMessage = message;
        anchor.announceForAccessibility(message);
        return true;
    }

    private final class ShuffleButton extends FrameLayout {
        private final TextView marker = text("", 10, INK, true);
        private final RadioGraphic symbol;

        ShuffleButton(View face, int width, int fill, int radius, int stroke) {
            super(MainActivity.this);
            symbol = face instanceof RadioGraphic graphic ? graphic : (RadioGraphic) ((LinearLayout) face).getChildAt(0);
            addView(face, new FrameLayout.LayoutParams(width, MATCH));
            marker.setGravity(Gravity.CENTER);
            marker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            marker.setBackground(background(ICE, 8, 0));
            FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(dp(15), dp(15), Gravity.TOP | Gravity.END);
            position.setMargins(0, dp(3), dp(3), 0);
            addView(marker, position);
            clickable(this, "Shuffle", () -> {
                ShuffleScope mode = ShuffleScope.cycle(preferences);
                updateShuffleIndicators();
                showOrderMessage(mode);
            }, fill, radius, stroke);
            refresh();
        }

        void refresh() {
            ShuffleScope scope = shuffleScope();
            symbol.setSequential(scope == ShuffleScope.SEQUENTIAL);
            marker.setVisibility(scope == ShuffleScope.GAME || scope == ShuffleScope.FAVOURITES ? View.VISIBLE : View.GONE);
            marker.setText(scope == ShuffleScope.GAME ? "1" : "♥");
            setContentDescription(getString(scope.label) + ". Tap to cycle.");
        }
    }

    private void refreshRadioSkin() {
        if (radioDialog == null || expanded == null
                || (expanded.skin == NowPlayingSkin.selected(preferences)
                    && expanded.backgroundMode == BackgroundMode.selected(preferences))) return;
        dismissControlHint();
        expanded = new Controls(true);
        radioDialog.setContentView(expanded.fullScreen());
        updateDiscoveryFooters();
        updatePlayback();
        if (radioDialog != null) radioDialog.getWindow().getDecorView().requestApplyInsets();
    }

    private void showNowPlaying() {
        dismissControlHint();
        if (radioDialog != null || openDialog != null || isFinishing() || currentStation() == null) return;
        Dialog dialog = new Dialog(this, android.R.style.Theme_Material_NoActionBar);
        expanded = new Controls(true);
        dialog.setContentView(expanded.fullScreen());
        updateDiscoveryFooters();
        dialog.setOnDismissListener(ignored -> {
            if (radioDialog == dialog) {
                dismissControlHint();
                radioDialog = null;
                expanded = null;
            }
        });
        radioDialog = dialog;
        updatePlayback();
        dialog.show();
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.setLayout(MATCH, MATCH);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams params = window.getAttributes();
            params.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(params);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            window.setNavigationBarContrastEnforced(false);
            WindowInsetsController bars = window.getInsetsController();
            if (bars != null) {
                bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                bars.hide(WindowInsets.Type.statusBars());
            }
        } else {
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN);
        }
        window.getDecorView().requestApplyInsets();
    }

    private void showSheet(View page) {
        dismissControlHint();
        showSheet(page, null);
    }

    private void showSheet(View page, Runnable afterDismiss) {
        dismissControlHint();
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout frame = vertical();
        frame.setPadding(dp(18), dp(10), dp(18), dp(10));
        GradientDrawable shape = background(SURFACE, 24, LINE);
        float corner = dp(24);
        shape.setCornerRadii(new float[]{corner, corner, corner, corner, 0, 0, 0, 0});
        frame.setBackground(shape);
        frame.addView(page, new LinearLayout.LayoutParams(MATCH, WRAP));
        dialog.setContentView(frame);
        dialog.setOnDismissListener(ignored -> {
            if (openDialog == dialog) {
                openDialog = null;
                gamePickerScroll = null;
                gamePickerFooter = null;
            }
            if (afterDismiss != null) root.post(() -> {
                if (openDialog == null && !isDestroyed() && !isFinishing() && !isChangingConfigurations()) {
                    afterDismiss.run();
                }
            });
        });
        openDialog = dialog;
        dialog.show();
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        int width = getResources().getConfiguration().screenWidthDp > 580 ? dp(580) : MATCH;
        window.setLayout(width, WRAP);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.63f);
    }

    private void offerRestore(Catalog.Station station) {
        if (catalog.gameExcluded(station.game)) { gameOptions(station.game); return; }
        dismissControlHint();
        new AlertDialog.Builder(this)
                .setTitle("Restore " + station.name + " to playback?")
                .setMessage("You’ll be able to select this station again. Shuffle, Next and Previous will include it too.")
                .setNegativeButton("Keep excluded", null)
                .setPositiveButton("Restore", (dialog, which) -> StationExclusions.set(preferences, station.id, false))
                .show();
    }

    private void showRecordingPicker(Catalog.Station station, boolean fromFavourites) {
        dismissControlHint();
        if (catalog.excluded(station)) { offerRestore(station); return; }
        if (recordingDialog != null || !catalog.available(station)) return;

        LinearLayout panel = vertical();
        panel.setPadding(dp(20), dp(8), dp(20), 0);
        TextView status = text("Checking recordings…", 14, MUTED, false);
        status.setPadding(0, dp(6), 0, dp(10));
        panel.addView(status);
        LinearLayout choices = vertical();
        ScrollView list = new ScrollView(this);
        list.addView(choices);
        panel.addView(list, new LinearLayout.LayoutParams(MATCH, WRAP));
        panel.addView(settingsAction("Exclude station from playback", () -> {
            if (recordingDialog != null) recordingDialog.dismiss();
            StationExclusions.set(preferences, station.id, true);
            Toast.makeText(this, station.name + " excluded. Tap its grey icon to restore it.", Toast.LENGTH_SHORT).show();
        }));
        panel.addView(reminderCheckbox(SOURCE_HINT_DISABLED), new LinearLayout.LayoutParams(MATCH, WRAP));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(station.name)
                .setView(panel)
                .setNegativeButton("Close", null)
                .create();
        recordingDialog = dialog;
        dialog.show();
        ListenableFuture<List<RadioDiscovery.Recording>> request =
                catalog.discovery.recordings(station.id, Collections.emptySet(), true);
        dialog.setOnDismissListener(ignored -> {
            request.cancel(false);
            if (recordingDialog == dialog) recordingDialog = null;
        });
        request.addListener(() -> {
            if (recordingDialog != dialog || !dialog.isShowing()) return;
            List<RadioDiscovery.Recording> recordings;
            try {
                recordings = request.get();
            } catch (Exception ignored) {
                recordings = Collections.emptyList();
            }
            status.setText(recordings.size() > 1 ? "Choose a recording to play."
                    : "No alternate recordings are playable right now.");
            // Keep the reminder checkbox visible even when several titles wrap.
            if (recordings.size() > 2) list.getLayoutParams().height = dp(210);
            RadioDiscovery.Source preferred = catalog.discovery.source(station.id);
            for (RadioDiscovery.Recording recording : recordings) {
                boolean saved = preferred != null && preferred.videoId().equals(recording.videoId());
                long seconds = recording.durationMs() / 1000;
                String duration = String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
                String summary = (saved ? "Preferred · " : "") + duration + " · " + recording.videoId();
                LinearLayout row = vertical();
                row.setPadding(dp(12), dp(8), dp(12), dp(8));
                TextView title = text(recording.title(), 14, TEXT, true);
                title.setMaxLines(2);
                title.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(title);
                row.addView(text(summary, 12, MUTED, false));
                LinearLayout.LayoutParams margin = new LinearLayout.LayoutParams(MATCH, WRAP);
                margin.bottomMargin = dp(5);
                choices.addView(row, margin);
                clickable(row, recording.title() + ", " + summary, () -> {
                    if (controller == null) {
                        Toast.makeText(this, "The player is unavailable", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Bundle arguments = new Bundle();
                    arguments.putString(RadioService.STATION_ID, station.id);
                    arguments.putString(RadioService.VIDEO_ID, recording.videoId());
                    arguments.putBoolean(RadioService.FAVOURITES_PLAYBACK, fromFavourites);
                    controller.sendCustomCommand(RadioService.PLAY_RECORDING, arguments);
                    dialog.dismiss();
                }, SURFACE, 8, LINE);
            }
        }, this::runOnUiThread);
    }

    private void selectStation(Catalog.Station station, View anchor) {
        if (catalog.excluded(station)) { offerRestore(station); return; }
        boolean fromFavourites = browsingFavourites;
        if (station == currentStation() && controller != null
                && controller.getPlayWhenReady() && controller.getPlayerError() == null) {
            if (preferences.getBoolean(RadioService.FAVOURITES_PLAYBACK, false) != fromFavourites) {
                tune(station, fromFavourites);
            }
            showNowPlaying();
            if (expanded != null) {
                View playButton = expanded.play;
                playButton.post(() -> showSourceHint(playButton));
            }
        } else {
            tune(station, fromFavourites);
            showSourceHint(anchor);
        }
    }

    private void tune(Catalog.Station station) {
        tune(station, false);
    }

    private void tune(Catalog.Station station, boolean fromFavourites) {
        if (!catalog.available(station)) return;
        pendingDirection = 0;
        if (controller == null) {
            if (unavailable) {
                Toast.makeText(this, "The player is unavailable", Toast.LENGTH_SHORT).show();
            } else {
                pendingTune = station;
                pendingFavouriteTune = fromFavourites;
                updatePlayback();
            }
            return;
        }
        Bundle arguments = new Bundle();
        arguments.putString(RadioService.STATION_ID, station.id);
        arguments.putBoolean(RadioService.FAVOURITES_PLAYBACK, fromFavourites);
        controller.sendCustomCommand(new SessionCommand(RadioService.TUNE, Bundle.EMPTY), arguments);
    }

    private void togglePlayback(View anchor) {
        if (controller == null) {
            Catalog.Station station = currentStation();
            tune(station, preferences.getBoolean(RadioService.FAVOURITES_PLAYBACK, false));
            if (station != null) showSourceHint(anchor);
        } else if (tuneStatus() == RadioService.TUNE_SEARCHING || tuneStatus() == RadioService.TUNE_CHANGING_SOURCE
                || (controller.getPlayWhenReady() && controller.getPlayerError() == null)) {
            controller.pause();
        } else {
            controller.play();
            showSourceHint(anchor);
        }
    }

    private void step(boolean forward) {
        int direction = forward ? 1 : -1;
        if (controller != null) {
            Bundle arguments = new Bundle();
            arguments.putInt(RadioService.STEP_DIRECTION, direction);
            ShuffleScope order = shuffleScope();
            var result = controller.sendCustomCommand(RadioService.STEP_STATION, arguments);
            result.addListener(() -> {
                if (isFinishing() || isDestroyed() || order != shuffleScope()) return;
                try {
                    if (result.get().resultCode == SessionResult.RESULT_SUCCESS) return;
                    String message = !forward && order != ShuffleScope.SEQUENTIAL ? "No previous station in history"
                            : order == ShuffleScope.FAVOURITES ? "No playable favourites" : "No other playable station";
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
                } catch (Exception ignored) {
                    // Controller disconnected while the request was in flight.
                }
            }, this::runOnUiThread);
            pendingDirection = 0;
        } else if (unavailable) {
            Toast.makeText(this, "The player is unavailable", Toast.LENGTH_SHORT).show();
        } else {
            pendingTune = null;
            pendingDirection = direction;
            updatePlayback();
        }
    }

    private Catalog.Station currentStation() {
        if (catalog.available(pendingTune)) return pendingTune;
        MediaItem item = controller == null ? null : controller.getCurrentMediaItem();
        String stationId = item == null
                ? preferences.getString(RadioService.STATION_ID, Catalog.DEFAULT_STATION) : item.mediaId;
        Catalog.Station station = catalog.station(stationId);
        return station != null && !catalog.excluded(station) && controller != null && controller.isPlaying() ? station
                : catalog.preferredStation(stationId);
    }

    private int tuneStatus() {
        return controller == null ? 0 : controller.getSessionExtras().getInt(RadioService.TUNE_STATUS);
    }

    private void updatePlayback() {
        Catalog.Station station = currentStation();
        mini.container.setVisibility(station == null ? View.GONE : View.VISIBLE);
        if (station == null) {
            lastShownStation = null;
            if (radioDialog != null) radioDialog.dismiss();
            for (GameCard card : visibleGameCards) card.update(null, false);
            for (Tile tile : visibleTiles) tile.update(null, false);
            return;
        }
        Catalog.Station previous = lastShownStation;
        if (pendingTune == null) lastShownStation = station;
        boolean playing = controller != null && controller.isPlaying();
        int tuneStatus = tuneStatus();
        boolean searching = tuneStatus == RadioService.TUNE_SEARCHING;
        boolean requested = searching || tuneStatus == RadioService.TUNE_CHANGING_SOURCE
                || (controller != null && controller.getPlayWhenReady() && controller.getPlayerError() == null);
        String subtitle = station.game.name;
        boolean showingTrack = false;
        if (unavailable) {
            subtitle = "Player unavailable";
        } else if (pendingTune != null || pendingDirection != 0) {
            subtitle = "Connecting…";
        } else if (controller != null) {
            if (tuneStatus == RadioService.TUNE_EXHAUSTED) {
                subtitle = "No station started · Tap play to retry";
            } else if (searching && !playing) {
                subtitle = "Tuning in…";
            } else if (tuneStatus == RadioService.TUNE_CHANGING_SOURCE) {
                subtitle = "Trying another source…";
            } else if (controller.getPlayerError() != null) {
                subtitle = "Stream unavailable · Tap play to retry";
            } else if (requested && controller.getPlaybackState() == Player.STATE_BUFFERING) {
                subtitle = tuneStatus == RadioService.TUNE_REBUFFERING ? "Buffering…" : "Tuning in…";
            } else if (controller.getCurrentMediaItem() != null
                    && station.id.equals(controller.getCurrentMediaItem().mediaId)
                    && controller.getMediaMetadata().artist != null) {
                subtitle = controller.getMediaMetadata().artist.toString();
                showingTrack = true;
            }
        }
        String miniSubtitle = usesGallery() && showingTrack ? station.game.name : subtitle;
        mini.update(station, requested, miniSubtitle);
        miniOpenDescription(station, miniSubtitle);
        if (expanded != null) expanded.update(station, requested, subtitle);
        if (pendingTune == null && previous != null && previous != station) {
            Bundle extras = controller == null ? Bundle.EMPTY : controller.getSessionExtras();
            boolean navigation = station.id.equals(extras.getString(RadioService.TUNE_TARGET));
            int direction = extras.getInt(RadioService.STEP_DIRECTION);
            boolean scanning = navigation && direction == 0;
            if (!usesGallery() && scanning && (station.game != game || browsingFavourites)
                    && !preferences.getBoolean(RadioService.FAVOURITES_PLAYBACK, false)) selectGame(station.game);
            if (expanded != null) {
                boolean movedBack = navigation ? direction < 0 : catalog.adjacent(previous, -1) == station;
                // Shuffle history uses a negative step so playback can return to the exact station.
                boolean reverseSweep = navigation && direction < 0 && expanded.picker != null
                        && shuffleScope() != ShuffleScope.SEQUENTIAL;
                expanded.turnDial(movedBack ? -1 : 1, scanning || reverseSweep, previous);
            }
        }
        for (Tile tile : visibleTiles) tile.update(station, playing);
        for (GameCard card : visibleGameCards) card.update(station, playing);
    }

    private void miniOpenDescription(Catalog.Station station, String subtitle) {
        LinearLayout row = (LinearLayout) mini.container.getChildAt(0);
        row.getChildAt(0).setContentDescription("Open now playing: " + station.name + ", " + subtitle);
    }

    private void improveLogoContrast(ImageView logo, Catalog.Station station, int padding) {
        if (!station.darkLogo) return;
        int inset = dp(padding);
        logo.setPadding(inset, inset, inset, inset);
        logo.setBackground(background(0xffc5cddb, 8, 0));
    }

    private int gameAccent(Catalog.Game game) {
        return (int) new ArgbEvaluator().evaluate(.36f, ICE, game.color);
    }

    static int galleryAccent(Catalog.Game game) {
        return Catalog.DEFAULT_GAME.equals(game.id) ? CORAL : game.color;
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private LinearLayout vertical() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout horizontal() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return view;
    }

    private void singleLine(TextView text) {
        text.setMaxLines(1);
        text.setEllipsize(TextUtils.TruncateAt.END);
    }

    private GradientDrawable background(int fill, int radius, int stroke) {
        GradientDrawable result = new GradientDrawable();
        result.setColor(fill);
        result.setCornerRadius(dp(radius));
        if (stroke != 0) result.setStroke(dp(1), stroke);
        return result;
    }

    private GradientDrawable glassSurface(int radius, int light, int dark, int edge) {
        GradientDrawable result = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{light, dark});
        result.setCornerRadius(dp(radius));
        result.setStroke(dp(1), edge);
        return result;
    }

    private RippleDrawable withRipple(GradientDrawable surface, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x2affffff),
                surface, background(Color.WHITE, radius, 0));
    }

    private FrameLayout iconButton(RadioGraphic.Icon icon, int color, String description,
                                   Runnable action, int fill, int radius) {
        FrameLayout button = new FrameLayout(this);
        button.addView(new RadioGraphic(this, icon, color, 22), new FrameLayout.LayoutParams(MATCH, MATCH));
        clickable(button, description, action, fill, radius, 0);
        return button;
    }

    private void clickable(View view, String description, Runnable action, int fill, int radius, int stroke) {
        view.setBackground(withRipple(background(fill, radius, stroke), radius));
        view.setContentDescription(description);
        view.setFocusable(true);
        view.setOnClickListener(ignored -> action.run());
    }
}
