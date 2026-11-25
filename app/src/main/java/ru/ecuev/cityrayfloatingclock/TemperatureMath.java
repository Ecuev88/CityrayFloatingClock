package ru.ecuev.cityrayfloatingclock;

final class TemperatureMath {
    private TemperatureMath() {}
    static boolean valid(double value) {
        return Double.isFinite(value) && value >= -60 && value <= 100;
    }
    static int round(double value) {
        if (!valid(value)) throw new IllegalArgumentException("Invalid temperature");
        int magnitude = (int) Math.floor(Math.abs(value) + 0.5);
        return value < 0 ? -magnitude : magnitude;
    }
    static String label(int value) { return (value > 0 ? "+" : value < 0 ? "−" : "") + Math.abs(value) + "°"; }
}
