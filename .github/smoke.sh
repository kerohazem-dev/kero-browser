mkdir -p /tmp/smoke
adb install -r app/build/outputs/apk/debug/app-debug.apk
for MODE in baseline opt; do
  adb shell am force-stop com.kerohazem.kerobrowser; sleep 3
  B=true; [ $MODE = opt ] && B=false
  adb logcat -c
  adb shell am start -a android.intent.action.VIEW -d "https://en.wikipedia.org/wiki/Android_(operating_system)" -n com.kerohazem.kerobrowser/.MainActivity --ez baseline $B
  sleep 60
  adb exec-out screencap -p > /tmp/smoke/$MODE.png
  adb shell dumpsys meminfo com.kerohazem.kerobrowser > /tmp/smoke/mem_$MODE.txt
  adb shell "ps -A | grep kerobrowser" > /tmp/smoke/ps_$MODE.txt
  adb logcat -d | grep -E "KeroBrowser:|FATAL|GeckoDebugConfig" | cut -c1-600 > /tmp/smoke/log_$MODE.txt
done
exit 0
