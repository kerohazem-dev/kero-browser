mkdir -p /tmp/smoke
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -c
adb shell am start -n com.kerohazem.kerobrowser/.MainActivity
sleep 45
adb exec-out screencap -p > /tmp/smoke/home.png
adb logcat -d > /tmp/smoke/log_full.txt
grep -E "KeroBrowser|UBO_" /tmp/smoke/log_full.txt > /tmp/smoke/log.txt
adb shell am start -a android.intent.action.VIEW -d "https://d3ward.github.io/toolz/adblock.html" com.kerohazem.kerobrowser
sleep 60
adb exec-out screencap -p > /tmp/smoke/adtest.png
adb shell dumpsys activity processes | grep -c kerobrowser > /tmp/smoke/alive.txt
adb logcat -d | grep -iE "fatal|AndroidRuntime|UBO_" | head -30 > /tmp/smoke/log2.txt
exit 0
