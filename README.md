# Airplane Remote
## Phone (once)
1. Open `AirplaneRemote` in Android Studio, let it sync (it creates the Gradle wrapper), run on the A15.
2. Enable USB debugging, then on Kali:
   adb shell pm grant com.earlixlabs.airplanectl android.permission.WRITE_SECURE_SETTINGS
3. Open the app -> Start server. Note IP + token.
## Linux / Windows
sudo apt install -y python3-tk adb
python3 client/airplane_client.py
- App mode: phone IP, port 8765, token.
- ADB mode (fallback, most reliable on Android 14): Settings > Developer options > Wireless debugging,
  pair once with `adb pair IP:PAIRPORT`, then use IP:PORT shown on the Wireless debugging screen.
