package ru.ecuev.cityrayfloatingclock;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.SystemClock;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Locale;

final class OneOsMedia {
    enum Source {
        UNKNOWN(""), ONLINE(""), RADIO("FM"), BT("Bluetooth"), USB("USB"),
        CPAA("CarPlay"), YUNTING("Yunting"), OTHER("");

        final String label;
        Source(String label) { this.label = label; }

        boolean isNative() { return this == RADIO || this == BT || this == USB || this == CPAA || this == YUNTING; }
    }

    static final class Reading {
        final Source source;
        final String details;
        final String status;
        final String title;
        final String artist;
        final Bitmap artwork;
        final boolean active;

        Reading(Source source, String details, String status, String title,
                String artist, Bitmap artwork, boolean active) {
            this.source = source;
            this.details = details;
            this.status = status;
            this.title = title;
            this.artist = artist;
            this.artwork = artwork;
            this.active = active;
        }
    }

    private static final String API = "com.geely.lib.oneosapi.OneOSApiManager";
    private static final String AUDIO_SOURCE = "com.geely.lib.oneosapi.mediacenter.constant.MediaCenterConstant$AudioSource";
    private static final String SOURCE_LISTENER = "com.geely.lib.oneosapi.mediacenter.listener.SourceStateListener";
    private static final String DIM = "com.ecarx.xui.adaptapi.diminteraction.DimInteraction";
    private static final String[] ONE_OS_GETTERS = {
        "getCurrentAudioSource", "getFocusedAudioSource", "getCurrentPsdAudioSource", "getFocusedPsdAudioSource"
    };
    private static final String[] ECARX_GETTERS = { "getCurrentSourceType", "getSelectedSourceType" };

    private final Context context;
    private final Runnable onSourceChanged;
    private Object manager;
    private static ClassLoader oneOsLoader;
    private String nativeProbe = "ожидание";
    private Object ecarx;
    private Object musicManager;
    private Object apiInstance;
    private Object listener;
    private Method removeListener;
    private long nextConnect;
    private String oneOsStatus = "ожидание";
    private String ecarxStatus = "ожидание";

    OneOsMedia(Context context, Runnable onSourceChanged) {
        this.context = context;
        this.onSourceChanged = onSourceChanged;
    }

    Reading read() {
        if ((manager == null || ecarx == null) && SystemClock.elapsedRealtime() >= nextConnect) {
            connect();
        }
        Source source = Source.UNKNOWN;
        String route = "";
        if (manager != null) {
            try {
                source = readSource(manager, false, ONE_OS_GETTERS);
                if (source != Source.UNKNOWN) route = "OneOS";
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                oneOsStatus = problem(error);
                disconnectManager();
                nextConnect = SystemClock.elapsedRealtime() + 4_000;
            }
        }
        Object playback = null;
        if (ecarx != null && (source == Source.UNKNOWN || source == Source.RADIO)) {
            try {
                playback = call(ecarx, "getPlaybackInfo");
                if (source == Source.UNKNOWN) {
                    source = readSource(ecarx, true, ECARX_GETTERS);
                    if (source == Source.UNKNOWN) source = sourceFrom(call(playback, "getSourceType"), true);
                    if (source != Source.UNKNOWN) route = "ECarX";
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                ecarxStatus = problem(error);
                ecarx = null;
                nextConnect = SystemClock.elapsedRealtime() + 4_000;
            }
        }
        String details = "";
        if (source == Source.RADIO) {
            details = radioDetails(playback, true);
            if (details.isEmpty() && manager != null) {
                try {
                    details = radioDetails(call(manager, "getPlaybackInfo"), false);
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // The media service can report only the source.
                }
            }
        }
        String track = "", artist = "";
        boolean active = false;
        if (manager != null && source.isNative()) {
            try {
                Object music = first(manager, "getMusicManager", "getMusicServiceManager");
                Object sourceCode = first(manager, "getCurrentAudioSource", "getFocusedAudioSource");
                if (music != null) {
                    Object media = callWithSource(music, "getCurrentMediaData", sourceCode);
                    if (media != null) {
                        track = asText(first(media, "getTitle", "getMusicName", "getSongName", "getName", "getMediaTitle"));
                        artist = asText(first(media, "getArtist", "getSinger", "getArtistName", "getAuthor"));
                    }
                    Object state = callWithSource(music, "getCurrentPlayState", sourceCode);
                    active = state instanceof Enum && ((Enum<?>)state).name().toUpperCase(Locale.ROOT).contains("PLAYING");
                    nativeProbe = media == null ? "MusicManager: без данных" : "MusicManager: данные получены";
                } else nativeProbe = "MusicManager недоступен";
                if (source == Source.RADIO && details.isEmpty()) {
                    Object radio = first(manager, "getRadioManager", "getRadioServiceManager");
                    if (radio != null) {
                        Object freq = call(radio, "getFrequency");
                        if (freq instanceof Number) {
                            double mhz=((Number)freq).doubleValue();
                            while (mhz>=760) mhz/=10;
                            if (mhz>=76 && mhz<=108) details=String.format(Locale.forLanguageTag("ru"),"%.1f МГц",mhz);
                        }
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                nativeProbe = "OEM чтение: " + problem(error);
            }
        }
        String status = "OneOS: " + oneOsStatus + " · ECarX: " + ecarxStatus + " · " + nativeProbe;
        if (!route.isEmpty()) status += " · источник: " + route;
        return new Reading(source, details, status, track, artist, null, active);
    }

    Object mediaCenter() { return manager; }

    void reset() {
        disconnectManager();
        ecarx = null;
        musicManager = null;
        apiInstance = null;
        nextConnect = 0;
    }

    private void connect() {
        nextConnect = SystemClock.elapsedRealtime() + 12_000;
        if (manager == null) {
            try {
                Class<?> api = resolveOneOsApi();
                Object instance = api.getMethod("getInstance", Context.class).invoke(null, context);
                apiInstance = instance;
                call(instance, "init");
                musicManager = first(instance, "getMusicManager", "getMusicServiceManager");
                manager = call(instance, "getMediaCenterManager");
                oneOsStatus = manager == null ? "медиасервис пока недоступен" : "подключён";
                if (manager != null) subscribe();
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                oneOsStatus = problem(error);
            }
        }
        if (ecarx == null) {
            try {
                Class<?> api = Class.forName(DIM);
                Object instance = api.getMethod("create", Context.class).invoke(null, context);
                ecarx = call(instance, "getMediaInteraction");
                ecarxStatus = ecarx == null ? "медиасервис пока недоступен" : "подключён";
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                ecarxStatus = problem(error);
            }
        }
    }

    private void subscribe() {
        try {
            Class<?> type = oneOsClass(SOURCE_LISTENER);
            Method add = manager.getClass().getMethod("addSourceStateListener", type);
            Method remove = manager.getClass().getMethod("removeSourceStateListener", type);
            Object proxy = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (self, method, args) -> {
                    switch (method.getName()) {
                        case "toString": return "Cityray audio source listener";
                        case "hashCode": return System.identityHashCode(self);
                        case "equals": return args != null && args.length == 1 && self == args[0];
                        default: onSourceChanged.run(); return null;
                    }
                });
            add.invoke(manager, proxy);
            listener = proxy;
            removeListener = remove;
            oneOsStatus = "подключён, события источника включены";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            oneOsStatus = "подключён, опрос источника";
        }
    }

    private void disconnectManager() {
        if (manager != null && removeListener != null) {
            try {
                removeListener.invoke(manager, listener);
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // The service may already have disconnected.
            }
        }
        manager = null;
        musicManager = null;
        apiInstance = null;
        listener = null;
        removeListener = null;
    }

    private Class<?> resolveOneOsApi() throws ClassNotFoundException {
        try { return Class.forName(API); }
        catch (ClassNotFoundException ignored) {
            for (String pkg : new String[]{"com.geely.mediawidget","com.geely.service.oneosapi"}) {
                try {
                    Context remote=context.createPackageContext(pkg,
                        Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
                    ClassLoader loader=remote.getClassLoader();
                    Class<?> cls=Class.forName(API,false,loader);
                    oneOsLoader=loader;
                    return cls;
                } catch (PackageManager.NameNotFoundException | ClassNotFoundException |
                         SecurityException | LinkageError unavailable) { }
            }
            throw new ClassNotFoundException(API);
        }
    }

    private static Class<?> oneOsClass(String name) throws ClassNotFoundException {
        return Class.forName(name,false,oneOsLoader==null?OneOsMedia.class.getClassLoader():oneOsLoader);
    }

    private static Object callWithSource(Object object, String name, Object source)
            throws ReflectiveOperationException {
        if (object==null || source==null) return null;
        for (Method method:object.getClass().getMethods()) {
            if (!method.getName().equals(name)||method.getParameterTypes().length!=1) continue;
            Class<?> type=method.getParameterTypes()[0];
            Object value=source;
            if (type==int.class || type==Integer.class) {
                if (source instanceof Number) value=((Number)source).intValue();
                else if (source instanceof Enum<?>) {
                    Object code=first(source,"getValue","getType");
                    value=code instanceof Number?((Number)code).intValue():((Enum<?>)source).ordinal();
                } else continue;
            } else if (!type.isInstance(source)) continue;
            return method.invoke(object,value);
        }
        return null;
    }

    private static String asText(Object val) {
        return val instanceof CharSequence?val.toString().trim():"";
    }

    private static Source readSource(Object target, boolean ecarx, String... getters) throws ReflectiveOperationException {
        for (String getter : getters) {
            Source source = sourceFrom(call(target, getter), ecarx);
            if (source != Source.UNKNOWN) return source;
        }
        return Source.UNKNOWN;
    }

    private static Source sourceFrom(Object value, boolean ecarx) throws ReflectiveOperationException {
        if (value instanceof Number) {
            int id = ((Number) value).intValue();
            if (ecarx) {
                switch (id) {
                    case 0: return Source.ONLINE;
                    case 1: case 2: case 8: return Source.RADIO;
                    case 6: return Source.BT;
                    case 7: case 10: return Source.USB;
                    case 3: return Source.OTHER;
                    default: return Source.UNKNOWN;
                }
            }
            try {
                Object[] values = oneOsClass(AUDIO_SOURCE).getEnumConstants();
                if (values == null) return Source.UNKNOWN;
                for (Object entry : values) {
                    Object code = first(entry, "getValue", "getType");
                    if (code instanceof Number && ((Number) code).intValue() == id) {
                        return sourceByName(((Enum<?>) entry).name());
                    }
                }
            } catch (ClassNotFoundException ignored) {
                return Source.UNKNOWN;
            }
            return Source.UNKNOWN;
        }
        if (value instanceof Enum<?>) return sourceByName(((Enum<?>) value).name());
        if (value instanceof CharSequence) return sourceByName(value.toString());
        if (value == null) return Source.UNKNOWN;
        Object name = first(value, "name", "getName", "getAudioSource", "getSourceType", "getType");
        if (name instanceof Number || name instanceof CharSequence || name instanceof Enum<?>) {
            return sourceFrom(name, ecarx);
        }
        return Source.UNKNOWN;
    }

    private static Source sourceByName(String name) {
        String source = name.toUpperCase(Locale.ROOT);
        if (source.contains("RADIO") || source.matches(".*(^|[_ -])FM($|[_ -]).*")) return Source.RADIO;
        if (source.contains("BLUETOOTH") || source.equals("BT") || source.contains("BT_MUSIC")) return Source.BT;
        if (source.contains("USB")) return Source.USB;
        if (source.contains("YUNTING")) return Source.YUNTING;
        if (source.contains("CARPLAY") || source.contains("CPAA") || source.contains("ANDROID_AUTO")) return Source.CPAA;
        if (source.contains("ONLINE") || source.contains("THIRD") || source.contains("LOCAL_APP")) return Source.ONLINE;
        if (source.contains("PHONE_CALL")) return Source.OTHER;
        return Source.UNKNOWN;
    }

    private static String radioDetails(Object playback, boolean fromEcarx) {
        if (playback == null) return "";
        try {
            if (sourceFrom(call(playback, "getSourceType"), fromEcarx) != Source.RADIO) {
                return "";
            }
            Object frequency = first(playback, "getFrequency", "getCurrentFrequency");
            if (frequency instanceof Number) {
                double mhz = ((Number) frequency).doubleValue();
                if (!Double.isFinite(mhz)) return "";
                while (mhz >= 760) mhz /= 10;
                if (mhz >= 76 && mhz <= 108) {
                    return String.format(Locale.forLanguageTag("ru"), "%.1f МГц", mhz);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Leave the radio card without a frequency if the firmware does not expose one.
        }
        return "";
    }

    private static Object first(Object target, String... methods) throws ReflectiveOperationException {
        for (String name : methods) {
            Object value = call(target, name);
            if (value != null) return value;
        }
        return null;
    }

    private static Object call(Object target, String method) throws ReflectiveOperationException {
        if (target == null) return null;
        try {
            return target.getClass().getMethod(method).invoke(target);
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    private static String problem(Throwable error) {
        if (error instanceof InvocationTargetException && error.getCause() != null) error = error.getCause();
        if (error instanceof ClassNotFoundException) return "API отсутствует";
        if (error instanceof SecurityException) return "доступ отклонён";
        return error.getClass().getSimpleName();
    }
}
