# 1.2.4 (42)
Wi-Fi radio state and actual access-point association determine OFF/ON/CONNECTED independently of default network.
Automatic monitoring only while associated; manual checks skip if not associated. Stop resets the result, discards obsolete callbacks,
and prevents subsequent requests; an already running blocking request may finish at its timeout. Network broadcasts refresh indicators
with existing 1.5s poll as fallback. Supplicant COMPLETED is preferred; legacy Wi-Fi network info is used only when unavailable.
Both whitelist classification algorithms, intervals, endpoints, warning artwork and user preferences preserved.
Real HU verification required.
