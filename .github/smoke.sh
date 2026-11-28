mkdir -p /tmp/smoke
tapText() { # tap center of node whose text contains $1
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1
  adb pull /sdcard/u.xml /tmp/smoke/u.xml >/dev/null 2>&1
  python3 - "$1" <<'PY'
import re,sys,subprocess
x=open('/tmp/smoke/u.xml',encoding='utf8').read()
for m in re.finditer(r'text="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x):
    if sys.argv[1] in m.group(1):
        a=list(map(int,m.groups()[1:]));cx=(a[0]+a[2])//2;cy=(a[1]+a[3])//2
        subprocess.call(['adb','shell','input','tap',str(cx),str(cy)]);print('tapped',m.group(1));break
else: print('notfound',sys.argv[1])
PY
}
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -c
adb shell am start -n com.kerohazem.kerobrowser/.MainActivity
sleep 40
adb exec-out screencap -p > /tmp/smoke/home.png
adb logcat -d | grep -E "KeroBrowser:|addons.webextension" | cut -c1-400 > /tmp/smoke/log.txt
W=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); echo $W > /tmp/smoke/size.txt
WW=${W%x*}; HH=${W#*x}
adb shell input tap $((WW*925/1000)) $((HH*81/1000))
sleep 2
adb exec-out screencap -p > /tmp/smoke/menu.png
tapText "فك الروابط" > /tmp/smoke/tap1.txt
sleep 2
adb shell input text "httpbin.org/redirect/3"
sleep 1
adb exec-out screencap -p > /tmp/smoke/unshort_in.png
tapText "فك الرابط" > /tmp/smoke/tap2.txt
sleep 12
adb exec-out screencap -p > /tmp/smoke/unshort_out.png
adb logcat -d | grep -E "KeroBrowser:|FATAL" | cut -c1-300 > /tmp/smoke/log2.txt
exit 0
