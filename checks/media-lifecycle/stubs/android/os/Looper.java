package android.os; public class Looper { public boolean stopped; private static final Looper main=new Looper(); public static Looper getMainLooper(){return main;} }
