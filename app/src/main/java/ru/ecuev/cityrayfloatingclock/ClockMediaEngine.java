package ru.ecuev.cityrayfloatingclock;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.service.notification.StatusBarNotification;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

/** Original MediaWidget 0.1.12 session selection and native enrichment, adapted to an opt-in text overlay. */
final class ClockMediaEngine {
    interface Observer { void onCard(Card card); }
    static final class Card {
        final OneOsMedia.Source source;
        final Session session;
        final boolean systemKeys;
        final boolean nativeCommands;
        final String label;
        final String packageName;
        final String title;
        final String artist;
        final Bitmap artwork;
        final boolean playing;
        final boolean canPrevious;
        final boolean canPlay;
        final boolean canNext;

        Card(OneOsMedia.Source source, Session session, boolean systemKeys, String label,
                String title, String artist, Bitmap artwork) {
            this(source,session,systemKeys,label,title,artist,artwork,false,false);
        }

        Card(OneOsMedia.Source source, Session session, boolean systemKeys, String label,
                String title, String artist, Bitmap artwork, boolean nativePlaying) {
            this(source,session,systemKeys,label,title,artist,artwork,nativePlaying,false);
        }

        Card(OneOsMedia.Source source, Session session, boolean systemKeys, String label,
                String title, String artist, Bitmap artwork, boolean nativePlaying,
                boolean nativeCommands) {
            this.source = source;
            this.session = session;
            this.packageName = session == null ? "" : session.packageName;
            this.systemKeys = systemKeys;
            this.nativeCommands = nativeCommands;
            this.label = label;
            this.title = title;
            this.artist = artist;
            this.artwork = artwork;
            playing = (session != null && isPlaying(session.state)) || (session == null && nativePlaying);
            canPrevious = systemKeys || nativeCommands || (session != null && session.can(PlaybackState.ACTION_SKIP_TO_PREVIOUS));
            long playAction = playing ? PlaybackState.ACTION_PAUSE : PlaybackState.ACTION_PLAY;
            canPlay = systemKeys || nativeCommands || (session != null && session.can(playAction | PlaybackState.ACTION_PLAY_PAUSE));
            canNext = systemKeys || nativeCommands || (session != null && session.can(PlaybackState.ACTION_SKIP_TO_NEXT));
        }

        boolean sameTarget(Card other) {
            return other != null && source == other.source && session == other.session && systemKeys == other.systemKeys
                    && nativeCommands == other.nativeCommands;
        }

        boolean sameAppearance(Card other) {
            return sameTarget(other) && label.equals(other.label) && title.equals(other.title)
                && artist.equals(other.artist) && artwork == other.artwork && playing == other.playing
                && canPrevious == other.canPrevious && canPlay == other.canPlay && canNext == other.canNext;
        }
    }

    private final Context context;
    private final HandlerThread thread;
    private final Handler worker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MediaSessionManager sessions;
    private final ComponentName listenerName;
    private final NotificationManager notifications;
    private final PowerManager power;
    private final OneOsMedia oneOs;
    private final NativeMediaLink nativeMedia;
    private final MediaPortLog debug;
    private final Observer observer;
    private int loggedSessions = -1;
    private boolean sessionListenerRegistered, sessionAccess, sessionsRead;
    private final Map<MediaSession.Token, Session> watches = new LinkedHashMap<>();
    private final Map<String, MediaNote> mediaNotes = new HashMap<>();
    private final MediaSessionManager.OnActiveSessionsChangedListener sessionListener = this::onSessionsChanged;
    private final Runnable poll = () -> refresh(false);
    private ClockMediaListener notificationListener;
    private volatile boolean monitoring = true;
    private Card renderedCard;
    // Constructors/close are main-thread only. Serialize teardown and subsequent OEM attachment.
    private static CountDownLatch previousClose = new CountDownLatch(0);
    private final CountDownLatch predecessor;
    private final CountDownLatch closed = new CountDownLatch(1);
    private boolean started;

    ClockMediaEngine(Context context, Observer observer) {
        this.context = context.getApplicationContext();
        this.observer = observer;
        debug = new MediaPortLog(this.context);
        sessions = context.getSystemService(MediaSessionManager.class);
        notifications = context.getSystemService(NotificationManager.class);
        power = context.getSystemService(PowerManager.class);
        listenerName = new ComponentName(context, ClockMediaListener.class);
        predecessor = previousClose;
        previousClose = closed;
        thread = new HandlerThread("Cityray clock media 0.1.12", android.os.Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        worker = new Handler(thread.getLooper());
        oneOs = new OneOsMedia(this.context, this::sourceChanged);
        nativeMedia = new NativeMediaLink(this.context, this::sourceChanged);
        worker.post(this::startWhenReady);
        ClockMediaListener.attach(this, this.context);
    }
    private void startWhenReady() {
        if (!monitoring) return;
        if (predecessor.getCount() != 0) { worker.postDelayed(this::startWhenReady, 100L); return; }
        started = true;
        readNotifications();
        refresh(true);
    }
    private void sourceChanged() {
        if (monitoring) worker.post(() -> { if (monitoring && started) refresh(false); });
    }
    private boolean hasAccess() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 27)
                return notifications != null && notifications.isNotificationListenerAccessGranted(listenerName);
            String enabled = android.provider.Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners");
            if (enabled != null) for (String name : enabled.split(":"))
                if (listenerName.equals(ComponentName.unflattenFromString(name))) return true;
        } catch (RuntimeException ignored) { }
        return false;
    }
    void listenerChanged(ClockMediaListener listener, boolean connected) {
        if (!monitoring) return;
        worker.post(() -> {
            if (!monitoring) return;
            if (connected) notificationListener = listener;
            else if (notificationListener == listener) notificationListener = null;
            if (started) { readNotifications(); refresh(false); }
        });
    }
    void mediaNotificationChanged() {
        if (monitoring) worker.post(() -> { if (monitoring && started) { readNotifications(); refresh(false); } });
    }
    void close() {
        if (!monitoring) return;
        monitoring = false;
        ClockMediaListener.detach(this);
        main.removeCallbacksAndMessages(null);
        worker.removeCallbacksAndMessages(null);
        worker.post(this::finishClose);
    }
    private void finishClose() {
        // A rapid off/on/off must not let a later instance overtake older teardown.
        if (predecessor.getCount() != 0) { worker.postDelayed(this::finishClose, 100L); return; }
        try {
            if (started) {
                try { stopSessions(); } catch (RuntimeException | LinkageError e) { debug.warn("STOP", e.getClass().getSimpleName()); }
                try { nativeMedia.reset(); } catch (RuntimeException | LinkageError e) { debug.warn("STOP", e.getClass().getSimpleName()); }
                try { oneOs.reset(); } catch (RuntimeException | LinkageError e) { debug.warn("STOP", e.getClass().getSimpleName()); }
            }
        } finally {
            notificationListener = null;
            watches.clear(); mediaNotes.clear(); renderedCard = null;
            worker.removeCallbacksAndMessages(null);
            thread.quitSafely();
            closed.countDown();
        }
    }
    private void refresh(boolean forceRender) {
        if (!monitoring || !started) return;
        try {
            syncSessions(false);
            if (!monitoring) return;
            OneOsMedia.Reading original = oneOs.read();
            if (!monitoring) return;
            nativeMedia.attach(oneOs.mediaCenter());
            if (!monitoring) return;
            OneOsMedia.Reading reading = nativeMedia.enrich(original);
            if (!monitoring) return;
            Card next = readCard(reading);
            boolean changed = forceRender || !next.sameAppearance(renderedCard);
            renderedCard = next;
            if (changed) main.post(() -> { if (monitoring) observer.onCard(next); });
        } catch (RuntimeException | LinkageError e) {
            debug.error("REFRESH", "Чтение медиаданных недоступно", e);
        } finally {
            worker.removeCallbacks(poll);
            if (monitoring && power != null && power.isInteractive()) worker.postDelayed(poll, 4_000L);
        }
    }
    private Card readCard(OneOsMedia.Reading reading) {
        OneOsMedia.Source source = reading.source;
        if (source == OneOsMedia.Source.OTHER) {
            return new Card(source, null, false, "МЕДИА", "Автомобильный источник", "", null);
        }
        Session chosen = chooseSession(source);
        if (source.isNative() && nativeMedia.canCommand(source)) chosen = null;
        if (source.isNative() && chosen == null) {
            boolean useSystemKeys = false; // No unverified global media-key routing
            String detail = !reading.details.isEmpty() ? reading.details
                : source == OneOsMedia.Source.RADIO ? "Радио" : source.label;
            return new Card(source, null, useSystemKeys, source.label,
                first(reading.title, detail), reading.artist, reading.artwork, reading.active,
                nativeMedia.canCommand(source));
        }
        if (chosen == null) {
            String artist = sessionAccess ? "" : "Разреши доступ к уведомлениям";
            return new Card(source, null, false, "МЕДИА", "Нет воспроизведения", artist, null);
        }
        MediaNote note = mediaNotes.get(chosen.packageName);
        if (note != null && note.token != null && !chosen.token.equals(note.token)) note = null;
        String title = first(chosen.title, note == null ? "" : note.title);
        String artist = first(chosen.artist, note == null ? "" : note.artist);
        Bitmap art = chosen.art != null ? chosen.art : note == null ? null : note.art;
        String label = source.isNative() ? source.label : chosen.appName;
        if (title.isEmpty() && source.isNative()) title = reading.details;
        return new Card(source, chosen, false, label, first(title, source.isNative() ? label : "Без названия"), artist, art);
    }

    private Session chooseSession(OneOsMedia.Source source) {
        if (source.isNative()) {
            Session paused = null;
            for (Session session : watches.values()) {
                if (session.nativeSource != source) continue;
                if (isPlaying(session.state)) return session;
                if (paused == null) paused = session;
            }
            return paused;
        }
        Session paused = null;
        for (Session session : watches.values()) {
            if (source == OneOsMedia.Source.ONLINE && session.nativeSource.isNative()) continue;
            if (isPlaying(session.state)) return session;
            if (session.state != null && session.state.getState() == PlaybackState.STATE_PAUSED) {
                if (renderedCard != null && renderedCard.session == session) paused = session;
                else if (paused == null) paused = session;
            }
        }
        return paused;
    }

    private void syncSessions(boolean reload) {
        if (!monitoring) return;
        boolean granted = hasAccess();
        if(granted!=sessionAccess){
            debug.event("SESSION","Доступ к медиасессиям "+(granted?"разрешён":"недоступен"));
        }
        if (!granted || sessions == null) {
            mediaNotes.clear();
            stopSessions();
            sessionAccess = false;
            return;
        }
        sessionAccess = true;
        try {
            if (!sessionListenerRegistered) {
                sessions.addOnActiveSessionsChangedListener(sessionListener, listenerName, worker);
                sessionListenerRegistered = true;
                reload = true;
            }
            if (monitoring && (reload || !sessionsRead)) replaceSessions(sessions.getActiveSessions(listenerName));
        } catch (RuntimeException error) {
            debug.error("SESSION","Ошибка регистрации или чтения медиасессий",error);
            stopSessions();
        }
    }

    private void onSessionsChanged(List<MediaController> controllers) {
        if (!monitoring || !started || !sessionListenerRegistered) return;
        replaceSessions(controllers);
        refresh(false);
    }

    private void replaceSessions(List<MediaController> controllers) {
        Map<MediaSession.Token, Session> old = new LinkedHashMap<>(watches);
        watches.clear();
        sessionsRead = controllers != null;
        if (controllers == null) controllers = Collections.emptyList();
        if(loggedSessions!=controllers.size()){
            debug.event("SESSION","Число активных медиасессий="+controllers.size());
            loggedSessions=controllers.size();
        }
        for (MediaController controller : controllers) {
            if (!monitoring) break;
            try {
                MediaSession.Token token = controller.getSessionToken();
                if (watches.containsKey(token)) continue;
                Session watch = old.remove(token);
                if (watch == null) watch = new Session(controller);
                watches.put(token, watch);
            } catch (RuntimeException ignored) {
                debug.warn("SESSION","Сессия исчезла во время регистрации: "+
                    ignored.getClass().getSimpleName());
                sessionsRead = false;
            }
        }
        for (Session retired : old.values()) retired.close();
    }

    private void stopSessions() {
        if (sessionListenerRegistered) {
            try {
                sessions.removeOnActiveSessionsChangedListener(sessionListener);
            } catch (RuntimeException ignored) {
                // The system service may already have dropped this registration.
            }
        }
        sessionListenerRegistered = false;
        sessionsRead = false;
        for (Session session : watches.values()) session.close();
        watches.clear();
    }

    private void readNotifications() {
        if (!monitoring) return;
        Map<String, MediaNote> old = new HashMap<>(mediaNotes);
        mediaNotes.clear();
        if (notificationListener == null) return;
        try {
            StatusBarNotification[] active = notificationListener.getActiveNotifications();
            if (active == null) return;
            for (StatusBarNotification entry : active) {
                if (!monitoring) return;
                Notification notification = entry.getNotification();
                if (!ClockMediaListener.isMedia(notification)) continue;
                String name = entry.getPackageName();
                MediaNote previous = mediaNotes.get(name);
                if (previous != null && previous.time >= entry.getPostTime()) continue;
                MediaNote cached = old.get(name);
                if (cached != null && cached.time == entry.getPostTime() && cached.key.equals(entry.getKey())) {
                    mediaNotes.put(name, cached);
                } else {
                    mediaNotes.put(name, new MediaNote(entry));
                }
            }
        } catch (RuntimeException ignored) {
            // The notification listener may have been disconnected.
        }
    }

    private String appLabel(String packageName) {
        try {
            return context.getPackageManager().getApplicationInfo(packageName, 0)
                .loadLabel(context.getPackageManager()).toString();
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            return packageName;
        }
    }

    private static OneOsMedia.Source detectNative(String packageName) {
        String name = packageName.toLowerCase(Locale.ROOT);
        if (!(name.startsWith("com.geely.") || name.startsWith("com.ecarx.") || name.equals("com.android.bluetooth"))) {
            return OneOsMedia.Source.UNKNOWN;
        }
        if (name.contains("radio")) return OneOsMedia.Source.RADIO;
        if (name.contains("bluetooth") || name.endsWith(".btmusic")) return OneOsMedia.Source.BT;
        if (name.contains("usb")) return OneOsMedia.Source.USB;
        return OneOsMedia.Source.UNKNOWN;
    }

    private static boolean isPlaying(PlaybackState state) {
        if (state == null) return false;
        int value = state.getState();
        return value == PlaybackState.STATE_PLAYING || value == PlaybackState.STATE_BUFFERING
            || value == PlaybackState.STATE_FAST_FORWARDING || value == PlaybackState.STATE_REWINDING;
    }

    private static String first(CharSequence... values) {
        for (CharSequence value : values) {
            if (value != null) {
                String text = value.toString().trim();
                if (!text.isEmpty() && !"<unknown>".equalsIgnoreCase(text)) return text;
            }
        }
        return "";
    }
    private final class Session {
        final MediaController controller;
        final MediaSession.Token token;
        final String packageName;
        final String appName;
        final OneOsMedia.Source nativeSource;
        PlaybackState state;
        String title;
        String artist;
        Bitmap art;
        final MediaController.Callback callback = new MediaController.Callback() {
            @Override public void onMetadataChanged(MediaMetadata metadata) {
                if (!isCurrent()) return;
                readMetadata(metadata);
                refresh(false);
            }

            @Override public void onPlaybackStateChanged(PlaybackState state) {
                if (!isCurrent()) return;
                Session.this.state = state;
                refresh(false);
            }

            @Override public void onSessionDestroyed() {
                if (!isCurrent()) return;
                syncSessions(true);
                refresh(false);
            }
        };

        Session(MediaController controller) {
            this.controller = controller;
            token = controller.getSessionToken();
            packageName = controller.getPackageName();
            appName = appLabel(packageName);
            nativeSource = detectNative(packageName);
            state = controller.getPlaybackState();
            readMetadata(controller.getMetadata());
            controller.registerCallback(callback, worker);
        }

        boolean isCurrent() { return monitoring && watches.get(token) == this; }

        boolean has(long actions) { return state != null && (state.getActions() & actions) != 0; }

        boolean can(long actions) { return state != null && has(actions); }

        void close() { try { controller.unregisterCallback(callback); } catch (RuntimeException ignored) { } }

        void readMetadata(MediaMetadata metadata) {
            title = metadata == null ? "" : first(metadata.getString(MediaMetadata.METADATA_KEY_TITLE),
                metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE));
            artist = metadata == null ? "" : first(metadata.getString(MediaMetadata.METADATA_KEY_ARTIST),
                metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
                metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST));
            art = null; // text-only strip: no artwork retrieval
        }
    }

    private final class MediaNote {
        final MediaSession.Token token;
        final long time;
        final String key;
        final String title;
        final String artist;
        final Bitmap art;

        MediaNote(StatusBarNotification notification) {
            Notification note = notification.getNotification();
            token = note.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION);
            time = notification.getPostTime();
            key = notification.getKey();
            title = first(note.extras.getCharSequence(Notification.EXTRA_TITLE));
            artist = first(note.extras.getCharSequence(Notification.EXTRA_TEXT));
            art = null; // text-only strip
        }
    }
}
