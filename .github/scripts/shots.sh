#!/bin/bash
P=at.b05.rovia.debug; A=$P/com.stradaos.launcher; O=out; mkdir -p $O
shot() { adb shell screencap -p /data/local/tmp/s.png; adb pull /data/local/tmp/s.png $O/$1.png >/dev/null; echo "Bild $1"; }
go() { adb shell "am start -n $A.Main --es prueba '$1'" >/dev/null; sleep ${2:-4}; }
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put system screen_off_timeout 3600000
adb shell settings put system time_12_24 24; adb shell wm size 1280x720; adb shell wm density 160; sleep 4
adb push musik /sdcard/Music/ >/dev/null
adb install -r -g rovia.apk | tail -1
adb shell cmd notification allow_listener $A.MediaListener
( echo '16.52356 47.84545' > /tmp/ort; while true; do adb emu geo fix $(cat /tmp/ort) 180 9 $(cat /tmp/kn 2>/dev/null || echo 27) >/dev/null 2>&1; sleep 2; done ) & GEO=$!
adb logcat -c
go saltar 14; go idioma:de 8; go unidad:kmh 3; go pref:hide_navbar=true 4
go karten:AT:at-burgenland,at-niederosterreich,at-wien 5
for i in $(seq 1 40); do sleep 3; adb shell run-as $P ls files/karten 2>/dev/null | grep -q at-wien.json && break; done; sleep 4
adb shell run-as $P ls -la files/karten > $O/karten.txt
go tema:claro 7; go inicio 4; go pref:nav_alternatives=false 3; go pref-s:drive_quality=high 2
# Radarwarner: auf der A2 auf einen echten Standort zufahren (ohne Route), dann Testfälle in den Themes
fahrt() { python3 - "$@" > /tmp/weg <<'P'
import math,sys
la,lo,b,von,bis,st=map(float,sys.argv[1:])
m=von
while m<=bis:
    print('%.6f %.6f'%(lo+m*math.sin(math.radians(b))/111320/math.cos(math.radians(la)),la+m*math.cos(math.radians(b))/111320)); m+=st
P
}
adb shell appops set $P SYSTEM_ALERT_WINDOW allow
go tema:claro 6; go inicio 3; go tema-premium: 8; go navi-zu 2; echo 58 > /tmp/kn
fahrt 47.54276 16.12464 109 -1100 -240 60; while read l; do echo "$l" > /tmp/ort; sleep 2; done < /tmp/weg; shot radar-fahrt
adb shell dumpsys activity services $P | grep -E "RadarService|isForeground" > $O/radar.txt; adb logcat -d | grep -iE "Radarwarner|Blitzer" | tail >> $O/radar.txt
adb shell am start -n $A.PlayerActivity >/dev/null; sleep 4; fahrt 47.54276 16.12464 109 -1100 -300 60; while read l; do echo "$l" > /tmp/ort; sleep 2; done < /tmp/weg; shot radar-andere-app
adb shell am start -n $A.RadarActivity >/dev/null; sleep 5; shot radar-app; adb shell input swipe 1000 600 1000 200 300; sleep 2; shot radar-app2; adb shell input keyevent 4; sleep 2
echo 27 > /tmp/kn; echo '16.52356 47.84545' > /tmp/ort; sleep 5
for t in '' cristal cobalto aurora arco; do go "tema-premium:$t" 9; go vel:50 3; shot radar-${t:-normal}-ruhe; go radar-demo:C:350:50:62:B50 3; go vel:62 2; shot radar-${t:-normal}; go radar-demo:C:-1:0:0 3; done
go tema:oscuro 8; go vel:95 2; go radar-demo:I:1240:100:94:B37 4; shot radar-abschnitt; go radar-demo:R:180:0:48:Ringstraße 4; shot radar-ampel; go radar-demo:C:-1:0:0 2
go navi 25; go 'nav-ir:47.5036,16.5045,Oberpullendorf' 20; go vel:50 3; shot radar-navi-ruhe; go radar-demo:C:260:50:50:B50 4; shot radar-navi; go radar-demo:C:-1:0:0 2; go navi-zu 2; go nav-salir 3
adb shell wm size 720x1280; sleep 12; go vel:50 3; shot radar-hoch-ruhe; go radar-demo:C:350:50:62:B50 4; shot radar-hoch; go radar-demo:C:-1:0:0 2; adb shell am start -n $A.RadarActivity >/dev/null; sleep 5; shot radar-app-hoch; adb shell input keyevent 4; adb shell wm size 1280x720; sleep 8; go tema:claro 6
kill $GEO
adb logcat -d | grep -E "FATAL EXCEPTION" -A25 | head -120 > $O/crash.txt
adb logcat -d -s StradaOS StradaNav StradaGuard Rovia AndroidRuntime | tail -60 > $O/log.txt
adb shell run-as $P cat files/guard.txt > $O/guard.txt 2>/dev/null
exit 0
