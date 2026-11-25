package ru.ecuev.cityrayfloatingclock;

import android.content.Context;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;

/** Read-only ECARX sensor interface. No VHAL fallback, setters or subscriptions. */
final class TemperatureClient {
    static final int OUTSIDE = 1051392, INSIDE = 1051648;
    private final Context context;
    private Object sensor;
    private Method read;
    TemperatureClient(Context context) { this.context=context.getApplicationContext(); }
    private void connect() throws Throwable {
        if(sensor!=null && read!=null) return;
        ClassLoader loader=new MaintenanceClient(context).stockLoader();
        Class<?> type=Class.forName("com.ecarx.xui.adaptapi.car.Car",true,loader);
        Object car=type.getMethod("create",Context.class).invoke(null,context);
        if(car==null) throw new IllegalStateException("ECARX Car unavailable");
        Object manager=car.getClass().getMethod("getSensorManager").invoke(car);
        if(manager==null) throw new IllegalStateException("ECARX sensor unavailable");
        Method method=manager.getClass().getMethod("getSensorLatestValue",int.class);
        try { method.setAccessible(true); } catch(SecurityException ignored) {}
        sensor=manager; read=method;
    }
    double read(int id) throws Throwable {
        if(id!=OUTSIDE && id!=INSIDE) throw new IllegalArgumentException("Unexpected sensor");
        try {
            connect();
            Object value=read.invoke(sensor,id);
            return value instanceof Number ? ((Number)value).doubleValue() : Double.NaN;
        } catch(InvocationTargetException e) { sensor=null;read=null;throw e.getTargetException(); }
        catch(Throwable e) { sensor=null;read=null;throw e; }
    }
}
