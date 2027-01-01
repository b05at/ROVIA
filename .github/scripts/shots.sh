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
# Musik
adb shell am start -n $A.PlayerActivity >/dev/null; sleep 12; shot musik-leer
adb shell input tap 800 330; sleep 6; shot musik-spielt; adb shell dumpsys media_session | grep -A12 "ROVIA" | head -30 > $O/session.txt
go tema:claro 7; go inicio 4; go vel:50 5; sleep 8; shot start-hell
go tema:oscuro 7; go vel:50 5; sleep 8; shot start-dunkel
adb push app/src/main/assets/carbono/car_hatch_black.png /data/local/tmp/f.png >/dev/null; adb shell "run-as $P sh -c 'cat > files/car_custom.png' < /data/local/tmp/f.png"
go tema:claro 6; go vel:50 5; shot start-foto; go tueren:18 3; shot tueren-hell; go tueren:0 2; adb shell run-as $P rm files/car_custom.png; go tema:oscuro 6
go tueren:2 3; go vel:0 2; shot tueren-dunkel; go tueren:0 2; go cristal:music 3; go tueren:63 3; shot tueren-alle; go tueren:0 4; shot tueren-zu; go vel:50 3; shot player-karte
go cristal:car 2; go cristal:ocultar 5; go vel:50 3; shot nur-karte; go cristal:mostrar 4
go vel:50 2; go 'nav-ir:48.2082,16.3738,Wien' 20; shot routenwahl; go pref:nav_alternatives=false 3; go 'nav-ir:48.2082,16.3738,Wien' 20; go vel:50 3; shot navigation; go nav-salir 4
adb shell svc wifi disable; adb shell svc data disable; sleep 5
go 'nav-ir:47.5036,16.5045,Oberpullendorf' 12; go vel:50 3; shot navigation-offline; go nav-salir 4
adb shell svc wifi enable; adb shell svc data enable; sleep 6
adb shell am start -n $A.PlayerActivity >/dev/null; sleep 4; shot musik-titel
adb shell input tap 550 44; sleep 4; shot musik-alben
adb shell input tap 778 44; sleep 3; shot musik-ordner; adb shell input tap 463 44; sleep 2
go inicio 2; go karten-seite 9; shot karten
adb shell am start -n $A.RadioActivity >/dev/null; sleep 5; shot radio
go ajustes:7 6; shot einstellungen-karte; go inicio 3
go ajustes:5 6; shot einstellungen-darstellung; go inicio 3
go tema:claro 6; adb shell am start -n $A.PlayerActivity >/dev/null; sleep 4; shot musik-hell; adb shell input keyevent 85; sleep 2; shot musik-pause; go inicio 3
go tema-premium:arco 8; go vel:50 5; shot arco-ohne; go tueren:2 0.05; shot tuer-schwingt; sleep 3; shot arco-tuer; go tueren:0 3; adb shell input tap 480 250; sleep 4; shot arco-tippen
go pref-s:drive_quality=high 2; go navi 25; go vel:50 5; shot navi-frei
go 'nav-ir:47.5036,16.5045,Oberpullendorf' 20; go vel:50 5; sleep 10; shot navi-abend
adb shell input tap 1230 168; sleep 8; shot navi-hoch; adb shell input tap 1230 168; sleep 12; shot navi-oben; adb shell input tap 1230 168; sleep 5
go tema:oscuro 25; go vel:50 5; shot navi-nacht; go navi-zu 3; shot arco-dunkel; go nav-salir 3; go tema:claro 6
# Kreisverkehr und Abbiegespuren
echo '16.525376 47.840796' > /tmp/ort; sleep 8; go navi 20; go 'nav-ir:47.5036,16.5045,Oberpullendorf' 22; go vel:30 3; sleep 6; shot navi-kreisverkehr; sleep 1; shot navi-kreisverkehr2; go tema:oscuro 8; go navi 20; go vel:30 6; shot navi-kreisverkehr-nacht; go tema:claro 6; go nav-salir 3
echo '16.368695 48.202580' > /tmp/ort; sleep 8; go navi 20; go 'nav-ir:48.1850,16.3270,Wien' 25; go vel:30 3; sleep 8; shot navi-spuren; go nav-salir 3; go navi-zu 3
echo '16.52356 47.84545' > /tmp/ort; sleep 6
# Der 308 in den übrigen Themes, Türen zu und offen
for t in '' cobalto aurora; do go "tema-premium:$t" 9; go vel:0 4; shot auto-${t:-normal}; go tueren:3 4; shot auto-${t:-normal}-tuer; go tueren:0 3; done
go tema:oscuro 7; go tema-premium: 8; go inicio 4; go vel:50 3; shot auto-normal-dunkel; go tema:claro 6; go tema-premium:arco 8
go ajustes:1 6; shot einstellungen-auto; go inicio 3
adb shell wm size 720x1280; sleep 15; go vel:50 5; shot arco-hochkant; go navi 25; go vel:50 4; shot navi-hochkant; go navi-zu 3; go tema-premium:cristal 8; go vel:50 5; shot start-hochkant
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
