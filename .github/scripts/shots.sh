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
( echo '16.52356 47.84545' > /tmp/ort; while true; do adb emu geo fix $(cat /tmp/ort) 180 9 27 >/dev/null 2>&1; sleep 2; done ) & GEO=$!
adb logcat -c
go saltar 14; go idioma:de 8; go unidad:kmh 3; go pref:hide_navbar=true 4
go karten:AT:at-burgenland,at-niederosterreich,at-wien 5
for i in $(seq 1 40); do sleep 3; adb shell run-as $P ls files/karten 2>/dev/null | grep -q at-wien.json && break; done; sleep 4
adb shell run-as $P ls -la files/karten > $O/karten.txt
go tema:claro 7; go inicio 4; go tema-premium:arco 8; go pref:nav_alternatives=false 3; go pref-s:drive_quality=high 2
echo '16.525376 47.840796' > /tmp/ort; sleep 8; go navi 20; go 'nav-ir:47.5036,16.5045,Oberpullendorf' 22; go vel:30 6; shot k1; go tema:oscuro 8; shot k2; sleep 12; shot k3; go navi 15; shot k4
adb logcat -d | grep -E "at.b05.rovia|ANR|Choreographer|StradaCristal|lowmem|lmkd" | tail -80 > $O/leben.txt
go tema:claro 10; echo '16.368695 48.202580' > /tmp/ort; sleep 8; go navi 20; go 'nav-ir:48.1850,16.3270,Wien' 25; go vel:30 6; shot navi-spuren
kill $GEO
adb logcat -d | grep -E "FATAL EXCEPTION" -A25 | head -120 > $O/crash.txt
adb logcat -d -s StradaOS StradaNav StradaGuard Rovia AndroidRuntime | tail -60 > $O/log.txt
adb shell run-as $P cat files/guard.txt > $O/guard.txt 2>/dev/null
exit 0
