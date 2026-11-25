package ru.ecuev.cityrayfloatingclock;

import android.content.Context;
import android.os.Binder;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Locale;
import java.util.Map;

/**
 * Independent OneOS integration, based on observed vendor API signatures.
 *
 * No Atlas IPC and no code from third-party clients is required. Reflection keeps
 * the app installable when a particular OEM service is absent on a firmware.
 * All methods except callback dispatch are called on MediaEngine's worker thread.
 */
final class NativeMediaLink {
    private final Context context;
    private final Runnable changed;
    private Object center;
    private Object adapter;
    private Object radio;
    private Object musicCallback;
    private Object radioCallback;
    private String status = "OEM: не подключён";

    NativeMediaLink(Context context, Runnable changed) {
        this.context = context.getApplicationContext();
        this.changed = changed;
    }

    void attach(Object service) {
        if (center == service) return;
        detach();
        if (service == null) return;
        new MediaPortLog(context).event("ONEOS","OEM adapter: подключение к MediaCenter");
        center = service;
        adapter = get(center, "getMusicAdapterManager");
        radio = get(center, "getRadioManager");
        if (adapter != null) installMusicCallback();
        if (radio != null) installRadioCallback();
        status = "OEM: " + (adapter != null ? "музыка доступна" : "нет MusicAdapter")
                + ", " + (radio != null ? "радио доступно" : "нет RadioManager");
        new MediaPortLog(context).event("ONEOS",status);
    }

    private void detach() {
        if (adapter != null && musicCallback != null)
            invoke(adapter, "removeMusicStateListener", musicCallback);
        if (radio != null && radioCallback != null)
            invoke(radio, "closeRadio", radioCallback);
        center = null;
        adapter = null;
        radio = null;
        musicCallback = null;
        radioCallback = null;
        status = "OEM: не подключён";
    }

    void reset() {
        detach();
    }

    private void installMusicCallback() {
        try {
            Class<?> type = Class.forName(
                    "com.geely.lib.oneosapi.mediacenter.listener.MusicStateListener",
                    false, adapter.getClass().getClassLoader());
            Object receiver = Proxy.newProxyInstance(type.getClassLoader(),
                    new Class<?>[]{type}, (self, method, arguments) -> {
                        String name = method.getName();
                        if ("toString".equals(name)) return "Cityray native music callbacks";
                        if ("equals".equals(name)) return arguments != null
                                && arguments.length == 1 && self == arguments[0];
                        if ("hashCode".equals(name)) return System.identityHashCode(self);
                        if (name.startsWith("on")) changed.run();
                        return primitiveDefault(method.getReturnType());
                    });
            if (invoke(adapter, "addMusicStateListener", receiver).found)
                musicCallback = receiver;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            new MediaPortLog(context).warn("ONEOS","Подписка MusicStateListener не удалась: "+
                ignored.getClass().getSimpleName());
            status = "OEM: чтение без событий музыки";
        }
    }

    private void installRadioCallback() {
        try {
            Class<?> type = Class.forName(
                    "com.geely.lib.oneosapi.mediacenter.listener.IRadioStateListener",
                    false, radio.getClass().getClassLoader());
            final Binder binder = new Binder();
            Object receiver = Proxy.newProxyInstance(type.getClassLoader(),
                    new Class<?>[]{type}, (self, method, arguments) -> {
                        String name = method.getName();
                        if ("asBinder".equals(name)) return binder;
                        if ("equals".equals(name)) return arguments != null
                                && arguments.length == 1 && self == arguments[0];
                        if ("hashCode".equals(name)) return System.identityHashCode(self);
                        if ("toString".equals(name)) return "Cityray FM callbacks";
                        if (name.startsWith("on")) changed.run();
                        return primitiveDefault(method.getReturnType());
                    });
            Call registration = invoke(radio, "openRadioAsync", receiver);
            if (registration.found && registration.ok && !Boolean.FALSE.equals(registration.value))
                radioCallback = receiver;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Polling still works when vendor callback classes do not match.
        }
    }

    OneOsMedia.Reading enrich(OneOsMedia.Reading original) {
        if (center == null || !original.source.isNative()) return original;
        Object selected = get(center, "getCurrentAudioSource");
        if (selected == null || !matches(selected, original.source)) return original;

        String title = original.title;
        String artist = original.artist;
        String detail = original.details;
        boolean active = original.active;

        if (original.source == OneOsMedia.Source.RADIO && radio != null) {
            int band = asInt(get(radio, "getBand"), 0);
            Object frequency = get(radio, "getCurrentFrequency", band);
            if (frequency == null) {
                Object number = get(radio, "getFrequency");
                if (number instanceof Number) frequency = number;
            }
            int khz = frequency instanceof Number ? ((Number)frequency).intValue()
                    : asInt(prop(frequency, "getFrequency", "frequency"), 0);
            String formatted = fmFrequency(khz);
            if (!formatted.isEmpty()) detail = formatted;
            String station = text(prop(frequency, "getServiceName", "serviceName"));
            if (!station.isEmpty()) title = station;
            else if (title.isEmpty() || "Радио".equalsIgnoreCase(title))
                title = !formatted.isEmpty() ? formatted : "Радио";
            if (!formatted.isEmpty()) artist = formatted;
            active = asInt(get(radio, "getRadioStatus"), 0) == 0x1001;
        } else if (adapter != null) {
            Object data = get(adapter, "getCurrentMediaData");
            if (data == null) {
                Object managers = get(center, "getMusicManagerMap");
                if (managers instanceof Map) {
                    Object specific = ((Map<?, ?>)managers).get(selected);
                    data = get(specific, "getCurrentMediaData");
                }
            }
            if (data != null) {
                String candidate = text(prop(data, "getName", "name"));
                if (candidate.isEmpty()) candidate = text(prop(data, "getTitle", "title"));
                String performer = text(prop(data, "getArtist", "artist"));
                if (!candidate.isEmpty()) title = candidate;
                if (!performer.isEmpty()) artist = performer;
                // Text-only clock overlay: do not query or decode album artwork.

            }
            Object state = get(adapter, "getCurrentPlayState");
            if (state instanceof Enum<?>) {
                String stateName = ((Enum<?>)state).name();
                active = "MUSIC_STATE_PLAY".equals(stateName) || "PLAYING".equals(stateName);
            }
        }

        return new OneOsMedia.Reading(original.source, detail,
                original.status + " · " + status, title, artist, null, active);
    }

    boolean canCommand(OneOsMedia.Source source) {
        if (center == null || !source.isNative()) return false;
        Object actual = get(center, "getCurrentAudioSource");
        if (!matches(actual, source)) return false;
        if (source == OneOsMedia.Source.RADIO)
            return radio != null && isAvailable(radio);
        return adapter != null;
    }

    private static boolean isAvailable(Object service) {
        Object alive = get(service, "isAlive");
        return !(alive instanceof Boolean) || (Boolean)alive;
    }

    private static boolean matches(Object selected, OneOsMedia.Source expected) {
        if (!(selected instanceof Enum<?>)) return false;
        String name = ((Enum<?>)selected).name().toUpperCase(Locale.ROOT);
        switch(expected) {
            case RADIO: return name.endsWith("_RADIO");
            case BT: return name.endsWith("_BT");
            case USB: return name.endsWith("_USB");
            case CPAA: return name.endsWith("_CPAA");
            case YUNTING: return name.endsWith("_YUNTING");
            case ONLINE: return name.endsWith("_ONLINE");
            default: return false;
        }
    }

    private static String fmFrequency(int value) {
        if (value <= 0) return "";
        double mhz = value;
        while (mhz > 108) mhz /= 10d;
        if (mhz < 76 || mhz > 108) return "";
        return String.format(Locale.forLanguageTag("ru"), "FM %.1f МГц", mhz);
    }

    private static String text(Object value) {
        if (value == null) return "";
        String text = value instanceof CharSequence ? value.toString().trim() : "";
        if (text.length() > 150) text = text.substring(0,150);
        return text;
    }

    private static int asInt(Object value, int fallback) {
        return value instanceof Number ? ((Number)value).intValue() : fallback;
    }

    private static Object prop(Object target, String method, String field) {
        Object result = get(target,method);
        if (result != null) return result;
        if (target == null) return null;
        try {
            Field f = target.getClass().getField(field);
            return f.get(target);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    private static Object primitiveDefault(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }

    private static Object get(Object target, String name, Object... args) {
        Call result = invoke(target,name,args);
        return result.ok ? result.value : null;
    }

    private static final class Call {
        final boolean found;
        final boolean ok;
        final Object value;
        Call(boolean found, boolean ok, Object value) {
            this.found=found;
            this.ok=ok;
            this.value=value;
        }
    }

    private static Call invoke(Object target, String name, Object... args) {
        if (target == null) return new Call(false,false,null);
        for (Method method : target.getClass().getMethods()) {
            if (!method.getName().equals(name)
                    || method.getParameterTypes().length != args.length) continue;
            Class<?>[] types = method.getParameterTypes();
            boolean compatible=true;
            for (int i=0;i<types.length;i++) {
                Object arg=args[i];
                if (arg==null) {
                    if (types[i].isPrimitive()) compatible=false;
                } else if (types[i].isPrimitive()) {
                    if (!((types[i] == int.class || types[i] == long.class)
                            && arg instanceof Number)
                            && !(types[i] == boolean.class && arg instanceof Boolean))
                        compatible=false;
                } else if (!types[i].isInstance(arg)) compatible=false;
                if (!compatible) break;
            }
            if (!compatible) continue;
            try { return new Call(true,true,method.invoke(target,args)); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                return new Call(true,false,null);
            }
        }
        return new Call(false,false,null);
    }
}
