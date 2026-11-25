# Cityray Floating Clock 1.2

- Package ru.ecuev.cityrayfloatingclock, versionCode 38, versionName 1.2.
- Both new indicators are initially disabled; configure independently in Плавающие часы → Индикаторы.
- ECARX SENSOR_TYPE_TEMPERATURE_AMBIENT (1051392) and SENSOR_TYPE_TEMPERATURE_INDOOR (1051648). Read-only latest-value calls on a dedicated background worker at a 10 s fixed delay. Only enabled sensors, no periodic reads with both disabled or screen off. In-flight OEM calls may finish after cancellation; results are discarded by generation.
- No fallback to inaccurate VHAL value. Invalid/out-of-range/unavailable values hide the indicator; error transitions are logged. Zero and negative temperatures are valid. Firmware-dependent availability still requires vehicle testing.
- Three styles: thermometer + sun/car, thermometer + OUT/IN, text only OUT/IN. Independently configurable icon and text sizes/colors, position, drag lock, and opt-in use of the existing global automatic contrast (white/black adapt, custom colors retained).
- Whole degrees only, halves away from zero, no negative zero. Positive values have +. Settings included in backup.
- Previously saved settings and journal data unchanged. Temperature positioning defaults below the clock, adjustable independently.

- Added one-time vertical alignment in Плавающие часы → Индикаторы: center all indicator windows on the clock, preserve existing X, clamp Y to screen bounds. Includes media strip and hidden indicators; elements sharing X may overlap. Version unchanged. Six standalone Kotlin alignment checks passed; APK build not run.
