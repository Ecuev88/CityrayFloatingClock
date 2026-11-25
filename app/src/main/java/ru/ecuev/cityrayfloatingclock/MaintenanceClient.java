package ru.ecuev.cityrayfloatingclock;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import dalvik.system.DexClassLoader;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Reads OEM Geely/ECARX properties. Does not call any setter, CAN, or reset method. */
final class MaintenanceClient {
    static final int REMAINING_ID = 0x00403000;
    static final int INTERVAL_ID = 0x24500A00;
    static final String OEM_PACKAGE = "com.geely.settings";
    private final Context context;
    private Object glyCar;
    private Object ecarxCar;
    private Object sensor;
    private Object functions;
    private String connectionMessage="";
    private boolean warmedUp=false;

    static final class Sample {
        final double remainder;
        final int intervalKm;
        final String source;
        final String detail;
        Sample(double remainder, int intervalKm, String source, String detail) {
            this.remainder=remainder; this.intervalKm=intervalKm;
            this.source=source; this.detail=detail;
        }
        boolean valid() {
            if (!Double.isFinite(remainder) || remainder < 0 || remainder > 50000 ||
                    Math.abs(remainder-Math.rint(remainder)) > 0.05) return false;
            int r=(int)Math.rint(remainder);
            return OdometerEngine.plausible(r, intervalKm);
        }
        int roundedKm() { return (int)Math.rint(remainder); }
    }

    MaintenanceClient(Context ctx) { context=ctx.getApplicationContext(); }

    private static Object invoke(Object object, String name, Class<?>[] types, Object... args) throws Throwable {
        try {
            Method m=object.getClass().getMethod(name, types);
            try { m.setAccessible(true); } catch (SecurityException ignored) {}
            return m.invoke(object, args);
        } catch (InvocationTargetException e) { throw e.getTargetException(); }
    }
    private static String message(Throwable e) {
        return e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage());
    }
    private static Class<?> load(ClassLoader a, ClassLoader b, String name) throws Exception {
        try { return Class.forName(name, true, a); }
        catch (ClassNotFoundException missing) { return Class.forName(name, true, b); }
    }
    ClassLoader stockLoader() throws Exception {
        ApplicationInfo app=context.getPackageManager().getApplicationInfo(OEM_PACKAGE,0);
        boolean stock=(app.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))!=0;
        if (!stock) throw new SecurityException("com.geely.settings не является системным пакетом");
        try {
            Context stockContext=context.createPackageContext(OEM_PACKAGE,
                    Context.CONTEXT_INCLUDE_CODE|Context.CONTEXT_IGNORE_SECURITY);
            return stockContext.getClassLoader();
        } catch (Throwable e) {
            if (app.sourceDir == null || !new File(app.sourceDir).canRead())
                throw new IllegalStateException("Не удалось получить загрузчик штатного APK",e);
            return new DexClassLoader(app.sourceDir,context.getCodeCacheDir().getAbsolutePath(),null,
                    context.getClassLoader());
        }
    }
    private void connect() throws Exception {
        if (glyCar != null || sensor != null) return;
        ClassLoader loader=stockLoader();
        String problems="";
        try {
            Class<?> cls=load(loader,context.getClassLoader(),"com.geely.os.car.GlyCar");
            glyCar=cls.getMethod("create",Context.class).invoke(null,context);
        } catch(Throwable e){problems += "GlyCar: "+message(e)+"; ";}
        try {
            Class<?> cls=load(loader,context.getClassLoader(),"com.ecarx.xui.adaptapi.car.Car");
            ecarxCar=cls.getMethod("create",Context.class).invoke(null,context);
            if (ecarxCar != null) {
                sensor=invoke(ecarxCar,"getSensorManager",new Class<?>[0]);
                functions=invoke(ecarxCar,"getICarFunction",new Class<?>[0]);
            }
        } catch(Throwable e){problems += "ECARX: "+message(e)+"; ";}
        connectionMessage=problems.isEmpty()?"OEM API подключён":problems;
        if (glyCar == null && sensor == null)
            throw new IllegalStateException("Нет доступа к OEM API: " + connectionMessage);
        // The OEM API can briefly return zero before the car service is ready.
        if (!warmedUp) {
            warmedUp=true;
            try { Thread.sleep(2300L); }
            catch(InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }
    Sample read() throws Exception {
        connect();
        StringBuilder detail=new StringBuilder(connectionMessage);
        double rem=Double.NaN;
        String source="NONE";
        if (glyCar != null) {
            try {
                Object raw=invoke(glyCar,"getFloatProperty",new Class<?>[]{int.class},REMAINING_ID);
                if (raw instanceof Number) {
                    rem=((Number)raw).doubleValue();
                    source="IGlyCar.getFloatProperty";
                    detail.append(" | GlyCar remaining=").append(rem);
                } else detail.append(" | GlyCar unexpected: ").append(raw);
            } catch (Throwable e) { detail.append(" | GlyCar read: ").append(message(e)); }
        }
        if ((!Double.isFinite(rem) || (rem >= 0 && rem < 0.1)) && sensor != null) {
            try {
                Object raw=invoke(sensor,"getSensorLatestValue",new Class<?>[]{int.class},REMAINING_ID);
                if (raw instanceof Number) {
                    rem=((Number)raw).doubleValue();
                    source="ECARX ISensor.getSensorLatestValue";
                    detail.append(" | ECARX remaining=").append(rem);
                } else detail.append(" | ECARX unexpected: ").append(raw);
            } catch (Throwable e) { detail.append(" | Sensor read: ").append(message(e)); }
        }
        int interval=0;
        if (glyCar != null) {
            try {
                Object raw=invoke(glyCar,"getIntProperty",new Class<?>[]{int.class},INTERVAL_ID);
                if(raw instanceof Number) interval=((Number)raw).intValue();
                detail.append(" | GlyCar interval=").append(raw);
            } catch(Throwable e){detail.append(" | interval: ").append(message(e));}
        }
        if (interval <= 0 && functions != null) {
            try {
                Object raw=invoke(functions,"getFunctionValue",
                    new Class<?>[]{int.class,int.class},INTERVAL_ID,Integer.MIN_VALUE);
                if(raw instanceof Number) interval=((Number)raw).intValue();
                detail.append(" | ECARX interval=").append(raw);
            } catch(Throwable e){detail.append(" | function interval: ").append(message(e));}
        }
        if (interval <= 0 || interval > 50000) interval=0;
        return new Sample(rem, interval, source,detail.toString());
    }
    void close() {
        if(glyCar != null) {
            try { invoke(glyCar,"disconnect",new Class<?>[0]); } catch(Throwable ignored) {}
        }
        glyCar=null; ecarxCar=null; sensor=null; functions=null; warmedUp=false;
    }
}
