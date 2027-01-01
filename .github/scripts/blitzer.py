#!/usr/bin/env python3
"""Feste Blitzer, Rotlichtblitzer und Abschnittskontrollen aus OpenStreetMap (ODbL) für den Radarwarner.

Nur Länder, für die uns kein Verbot von Warnungen aus Ortsdaten bekannt ist. Bewusst NICHT dabei: Deutschland,
Schweiz, Frankreich, Slowakei, Irland, Zypern, Bosnien, Nordmazedonien.
Zeile: Art(C|R|S) Breite Länge km/h Richtung(-1 = beide) Straßenachse Straße Land [Ende-Breite Ende-Länge]
"""
import json, math, re, sys, time, urllib.parse, urllib.request
LAND = ['AT', 'CZ', 'HU', 'SI', 'HR', 'IT']
SERVER = ['https://overpass-api.de/api/interpreter', 'https://overpass.private.coffee/api/interpreter', 'https://overpass.kumi.systems/api/interpreter']
HW = '^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street)(_link)?$'

def ask(q):
    for i in range(9):
        u = SERVER[i % len(SERVER)]
        try:
            r = urllib.request.Request(u, urllib.parse.urlencode({'data': q}).encode(), {'User-Agent': 'ROVIA-Radarwarner (github.com/b05at/ROVIA)'})
            d = json.load(urllib.request.urlopen(r, timeout=400))
            if 'remark' in d: raise RuntimeError(d['remark'])
            return d['elements']
        except Exception as e:
            print('  ', u, e, file=sys.stderr); time.sleep(20 + 15 * i)
    raise SystemExit('Overpass antwortet nicht')

def brg(a, b):
    x = (b[1] - a[1]) * math.cos(math.radians((a[0] + b[0]) / 2)); y = b[0] - a[0]
    return math.degrees(math.atan2(x, y)) % 360
def dist(a, b): return math.hypot((a[0] - b[0]) * 111320, (a[1] - b[1]) * 111320 * math.cos(math.radians(a[0])))
def diff(a, b): return abs((a - b + 180) % 360 - 180)
def kmh(t):
    m = re.match(r'\s*(\d+)', t.get('maxspeed', '') or ''); return int(m.group(1)) if m and int(m.group(1)) <= 160 else 0

def near(p, ways, dr=None):
    """Nächste Straße: (Abstand, Richtung der Linie, Tags, Knoten liegt darauf)"""
    best = None
    k = 111320 * math.cos(math.radians(p[0]))
    for w in ways:
        b = w['bounds']
        if p[0] < b['minlat'] - 4e-4 or p[0] > b['maxlat'] + 4e-4 or p[1] < b['minlon'] - 6e-4 or p[1] > b['maxlon'] + 6e-4: continue
        g = w['geometry']
        for a, c in zip(g, g[1:]):
            ax, ay, cx, cy = (a['lon'] - p[1]) * k, (a['lat'] - p[0]) * 111320, (c['lon'] - p[1]) * k, (c['lat'] - p[0]) * 111320
            vx, vy = cx - ax, cy - ay; l = vx * vx + vy * vy
            if l < .01: continue
            u = max(0, min(1, -(ax * vx + ay * vy) / l)); d = math.hypot(ax + vx * u, ay + vy * u)
            if d > 30: continue
            if dr is not None and min(diff(dr, math.degrees(math.atan2(vx, vy))), 180 - diff(dr, math.degrees(math.atan2(vx, vy)))) > 50: d += 20   # Querstraße
            if best is None or d < best[0]: best = (d, math.degrees(math.atan2(vx, vy)) % 360, w['tags'])
    return best

out = []; zahl = {}
for cc in LAND:
    el = ask(f'''[out:json][timeout:300];area["ISO3166-1"="{cc}"][admin_level=2]->.a;
      node[highway=speed_camera](area.a)->.c;
      relation[type=enforcement][enforcement~"maxspeed|average_speed|traffic_signals"](area.a)->.r;
      node(r.r)->.n;(.c;.n;)->.p;.c out body;.r out body;.n out body;
      way(around.p:25)[highway~"{HW}"];out tags geom;''')
    nodes = {e['id']: e for e in el if e['type'] == 'node'}
    for e in el:
        if e['type'] == 'node' and e.get('tags'): nodes[e['id']] = e
    ways = [e for e in el if e['type'] == 'way' and 'geometry' in e]
    rels = {e['id']: e for e in el if e['type'] == 'relation'}.values()
    pos = lambda i: (nodes[i]['lat'], nodes[i]['lon'])
    row = []; used = set()
    def add(art, p, v, dr, ende=None):
        if art == 'S' and dr is None: dr = brg(p, ende)
        w = near(p, ways, dr)
        ax, strasse = -1, ''
        if w:
            ax = w[1]; t = w[2]; strasse = (t.get('ref') or t.get('name') or '').split(';')[0]
            v = v or kmh(t)
            if dr is None and (t.get('oneway') == 'yes' or t.get('highway') == 'motorway' or t.get('junction') == 'roundabout'): dr = ax
            if dr is not None:   # entlang der Straße ausrichten
                for x in (ax, (ax + 180) % 360):
                    if diff(x, dr) <= 60: dr = x
        for r in row:   # dieselbe Anlage doppelt eingetragen
            if r[0] == art and art != 'S' and dist(r[1], p) < 30 and (r[3] is None or dr is None or diff(r[3], dr) < 60):
                if r[2] == 0: r[2] = v
                return
        row.append([art, p, v, dr, ax, re.sub(r'\s+', ' ', strasse), ende])
    for r in rels:
        t = r['tags']; m = {}
        for x in r['members']:
            if x['type'] == 'node' and x['ref'] in nodes: m.setdefault(x['role'], []).append(x['ref'])
        dev, fr, to = m.get('device', []), m.get('from', []), m.get('to', [])
        v = kmh(t)
        if 'average_speed' in t['enforcement']:
            if fr and to and dist(pos(fr[0]), pos(to[0])) > 200: add('S', pos(fr[0]), v, None, pos(to[0])); used.update(dev + fr + to)
            continue
        art = 'C' if 'maxspeed' in t['enforcement'] else 'R'
        for d in dev:
            dr = None
            z = pos(to[0]) if to and dist(pos(to[0]), pos(d)) > 12 else pos(d)
            if fr and dist(pos(fr[0]), z) > 12: dr = brg(pos(fr[0]), z)
            add(art, pos(d), v or kmh(nodes[d].get('tags', {})), dr); used.add(d)
    for i, n in nodes.items():
        t = n.get('tags') or {}
        if t.get('highway') != 'speed_camera' or i in used: continue
        add('C', pos(i), kmh(t), None)
    # Kameras einer Abschnittskontrolle nicht zusätzlich als Blitzer melden
    sec = [r for r in row if r[0] == 'S']
    row = [r for r in row if r[0] == 'S' or not any(dist(r[1], s[1]) < 60 or dist(r[1], s[6]) < 60 for s in sec)]
    zahl[cc] = (sum(r[0] == 'C' for r in row), sum(r[0] == 'R' for r in row), len(sec)); print(cc, zahl[cc], file=sys.stderr)
    for a, p, v, dr, ax, st, en in row:
        out.append('\t'.join([a, '%.5f' % p[0], '%.5f' % p[1], str(v), str(-1 if dr is None else round(dr) % 360), str(-1 if ax < 0 else round(ax) % 360), st, cc] + (['%.5f' % en[0], '%.5f' % en[1]] if en else [])))
    time.sleep(10)
if zahl['AT'][0] < 200 or len(out) < 1000: raise SystemExit('Zu wenige Einträge, alte Datei bleibt: %s' % zahl)
out.sort()
open(sys.argv[1], 'w').write('#ROVIA-Blitzer 1\t%s\t© OpenStreetMap-Mitwirkende, ODbL\n' % time.strftime('%Y-%m-%d', time.gmtime()) + '\n'.join(out) + '\n')
