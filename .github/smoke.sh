mkdir -p /tmp/smoke
adb install -r app/build/outputs/apk/debug/app-debug.apk
W=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); WW=${W%x*}; HH=${W#*x}
for MODE in baseline opt; do
  adb shell am force-stop com.kerohazem.kerobrowser; sleep 3
  B=true; [ $MODE = opt ] && B=false
  adb logcat -c
  adb shell am start -n com.kerohazem.kerobrowser/.MainActivity --ez baseline $B
  sleep 35
  adb exec-out screencap -p > /tmp/smoke/start_$MODE.png
  adb shell input tap $((WW*400/1000)) $((HH*81/1000))
  sleep 1
  adb shell input text "example.com"
  adb shell input keyevent 66
  sleep 25
  adb exec-out screencap -p > /tmp/smoke/typed_url_$MODE.png
  adb shell input tap $((WW*400/1000)) $((HH*81/1000))
  sleep 1
  adb shell input keyevent KEYCODE_CTRL_LEFT
  adb shell input keyevent --longpress KEYCODE_DEL
  adb shell input text "m.youtube.com"
  adb shell input keyevent 66
  sleep 30
  adb exec-out screencap -p > /tmp/smoke/typed_search_$MODE.png
  adb shell input tap $((WW*925/1000)) $((HH*81/1000)); sleep 2
  adb exec-out screencap -p > /tmp/smoke/menu_$MODE.png
  adb shell input keyevent 4; sleep 1
  adb logcat -d | grep -E "KeroBrowser:|FATAL|GeckoConsole.*(Error|error)" | cut -c1-400 | head -40 > /tmp/smoke/log_$MODE.txt
done
exit 0
