package ru.ecuev.cityrayfloatingclock;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Uses the read-only Android Automotive HIDL IVehicle.get() callback.
 * Best-effort: hidden interfaces can be inaccessible on some head units.
 * No set(), subscribe(), privileged permission changes, or CAN commands.
 */
final class HidlProbe {
    static final int G426_ENGINE_SPEED = 0x21401DA3;
    static final String SOURCE = "IVehicle(HIDL).get(0x21401DA3, areaId=0)";
    private static final int OK = 0;
    private static final int AVAILABLE = 0;

    private HidlProbe(){}
    static Object obtain() throws Throwable {
        Class<?> cls=Class.forName("android.hardware.automotive.vehicle.V2_0.IVehicle");
        Throwable last=null;
        try{return cls.getMethod("getService",String.class,boolean.class).invoke(null,"default",false);}
        catch(InvocationTargetException e){last=e.getTargetException();}
        catch(Throwable e){last=e;}
        try{return cls.getMethod("getService",String.class).invoke(null,"default");}
        catch(InvocationTargetException e){last=e.getTargetException();}
        catch(Throwable e){last=e;}
        try{return cls.getMethod("getService").invoke(null);}
        catch(InvocationTargetException e){last=e.getTargetException();}
        catch(Throwable e){last=e;}
        throw new IllegalStateException("IVehicle.getService: "+last);
    }
    static int readEngineSpeed(Object vehicle) throws Throwable {
        if(vehicle==null)throw new IllegalStateException("IVehicle.getService: null");
        Method m=null;
        for(Method method:vehicle.getClass().getMethods()){
            if(method.getName().equals("get") && method.getParameterTypes().length==2 &&
               method.getParameterTypes()[1].isInterface()){
                m=method;break;
            }
        }
        if(m==null)throw new NoSuchMethodException("IVehicle.get(VehiclePropValue, callback)");
        Class<?> requestType=m.getParameterTypes()[0];
        Object request=requestType.getConstructor().newInstance();
        requestType.getField("prop").setInt(request,G426_ENGINE_SPEED);
        requestType.getField("areaId").setInt(request,0);
        CountDownLatch done=new CountDownLatch(1);
        Object[] answer=new Object[2];
        Object callback=Proxy.newProxyInstance(m.getParameterTypes()[1].getClassLoader(),
                new Class<?>[]{m.getParameterTypes()[1]},(proxy,method,args)->{
                    if(method.getName().startsWith("onValues") || method.getName().startsWith("onValue")
                            || (args!=null&&args.length==2)){
                        if(args!=null && args.length>=2){answer[0]=args[0];answer[1]=args[1];}
                        done.countDown();
                    }
                    return null;
                });
        try{m.invoke(vehicle,request,callback);}
        catch(InvocationTargetException e){throw e.getTargetException();}
        if(!done.await(1500L,TimeUnit.MILLISECONDS))
            throw new IllegalStateException("Нет ответа callback IVehicle.get за 1500 мс");
        if (!(answer[0] instanceof Integer) || (Integer) answer[0] != OK) {
            throw new IllegalStateException("IVehicle.get: код ответа " + answer[0]);
        }
        Object raw = answer[1];
        if (raw == null) throw new IllegalStateException("IVehicle.get: пустой ответ");
        if (raw.getClass().getField("prop").getInt(raw) != G426_ENGINE_SPEED
                || raw.getClass().getField("areaId").getInt(raw) != 0) {
            throw new IllegalStateException("IVehicle.get: ответ для другого свойства");
        }
        int status = raw.getClass().getField("status").getInt(raw);
        if (status != AVAILABLE) {
            throw new IllegalStateException("IVehicle.get: статус свойства " + status);
        }
        Object value = raw.getClass().getField("value").get(raw);
        Object values = value == null ? null : value.getClass().getField("int32Values").get(value);
        if (!(values instanceof List<?>)) {
            throw new IllegalStateException("G426: нет int32Values");
        }
        List<?> numbers = (List<?>) values;
        if (numbers.size() != 1 || !(numbers.get(0) instanceof Integer)) {
            throw new IllegalStateException("G426: ожидалось одно целое значение");
        }
        int speed = (Integer) numbers.get(0);
        if (speed < 0) throw new IllegalStateException("G426: отрицательное значение " + speed);
        return speed;
    }
}
