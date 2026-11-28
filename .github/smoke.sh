mkdir -p /tmp/smoke
adb install -r app/build/outputs/apk/debug/app-debug.apk
W=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); WW=${W%x*}; HH=${W#*x}
adb logcat -c
adb shell am start -n com.kerohazem.kerobrowser/.MainActivity
sleep 30
adb exec-out screencap -p > /tmp/smoke/1_start.png
adb shell input tap $((WW*925/1000)) $((HH*81/1000)); sleep 2
adb exec-out screencap -p > /tmp/smoke/2_menu.png
adb shell input keyevent 4; sleep 1
adb shell input tap $((WW*400/1000)) $((HH*81/1000)); sleep 1
adb shell input text "https://m.youtube.com"
adb shell input keyevent 66
sleep 25
adb exec-out screencap -p > /tmp/smoke/3_youtube.png
adb shell input tap $((WW*400/1000)) $((HH*81/1000)); sleep 1
adb shell input keyevent 67
adb shell input text "https://en-wikipedia-org.translate.goog/wiki/Egypt?_x_tr_sl=auto%26_x_tr_tl=ar%26_x_tr_hl=ar"
adb shell input keyevent 66
sleep 30
adb exec-out screencap -p > /tmp/smoke/4_translate.png
adb shell input tap $((WW*925/1000)) $((HH*81/1000)); sleep 2
adb shell input swipe $((WW/2)) $((HH*70/100)) $((WW/2)) $((HH*20/100)) 300; sleep 1
adb exec-out screencap -p > /tmp/smoke/5_menu2.png
adb logcat -d | grep -E "KeroBrowser:|FATAL" | cut -c1-300 | head -30 > /tmp/smoke/log.txt
exit 0
