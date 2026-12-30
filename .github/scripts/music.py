# Erfundene Alben mit selbst erzeugten Tönen und Covern: nur für die Bildschirmfotos.
import os, subprocess, math
from PIL import Image, ImageDraw
A=[("Abendlicht","Nordbahn",(236,140,92),(74,44,110),["Letzter Zug","Brücke im Nebel","Halbe Stunde","Gleis sieben","Heimweg"]),
   ("Kilometer Null","Marie Lindner",(64,130,210),(18,30,66),["Aufbruch","Kilometer Null","Rückenwind","Zwischen den Orten"]),
   ("Seeufer","Trio Pannonia",(70,170,170),(16,58,78),["Schilf","Wellenschlag","Seeufer","Frühnebel"]),
   ("Nachtfahrt","Elektro Karl",(150,90,220),(20,16,44),["Tunnelblick","Nachtfahrt","Neonregen","Tacho","Morgengrauen"]),
   ("Weinberg","Die Kellergasse",(226,186,84),(96,72,24),["Erste Lese","Weinberg","Sturm","Am Lagerfeuer"]),
   ("Weit draußen","Jonas Hofer",(120,180,120),(26,56,48),["Feldweg","Weit draußen","Stille Straße"])]
for n,(al,ar,a,b,ts) in enumerate(A):
    d=f"musik/{ar}/{al}"; os.makedirs(d,exist_ok=True)
    im=Image.new('RGB',(600,600)); p=im.load()
    for y in range(600):
        for x in range(600): k=y/600; p[x,y]=tuple(int(a[i]*(1-k)+b[i]*k) for i in range(3))
    g=ImageDraw.Draw(im,'RGBA')
    for q in range(5):
        pts=[(x,330+q*52+26*math.sin(x/(70+17*n)+q*1.3+n)) for x in range(0,601,6)]+[(600,600),(0,600)]
        g.polygon(pts,fill=(*[int(c*(0.8-q*0.13)) for c in b],120))
    r=60+n*9; cx=150+n*62; g.ellipse((cx-r,210-r,cx+r,210+r),fill=(255,255,255,215))
    im.save(f"{d}/cover.jpg",quality=90)
    for i,t in enumerate(ts,1):
        s=170+((n*37+i*23)%110)
        subprocess.run(["ffmpeg","-v","error","-y","-f","lavfi","-i",f"sine=frequency={180+n*30+i*12}:duration={s}","-i",f"{d}/cover.jpg","-map","0:a","-map","1:v","-c:v","copy","-b:a","32k","-id3v2_version","3","-metadata",f"title={t}","-metadata",f"artist={ar}","-metadata",f"album={al}","-metadata",f"track={i}/{len(ts)}","-disposition:v","attached_pic",f"{d}/{i:02d} - {t}.mp3"],check=True)
