# Webasto Thermo Top C — Android diagnostic prototype

Build with Android Gradle Plugin 8.7.3 / Gradle 8.9.

The app connects to a paired ELM327 over Bluetooth SPP, selects ISO 14230/KWP fast init (ELM protocol 5), sets header 83 51 F1, sends ATFI, then reads only 2A 01 01 and 2A 01 02. No actuator or routine-control services are sent.

The temperature conversion is provisional and based on the Thermo Test calibration points recovered from the supplied diagnostic software. Validate displayed temperature against the heater's live temperature before relying on it.

Build: `gradle assembleDebug` from this directory.
