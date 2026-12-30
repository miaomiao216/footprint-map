#!/usr/bin/env python3
"""生成 assets/city-data.js：城市/地区行政边界（点亮城市用）。

数据源：
- 中国地级市：阿里 DataV 行政区边界 https://geo.datav.aliyun.com/areas_v3/bound/
  （坐标为 GCJ-02，这里迭代反算回 WGS-84，与 App 定位/瓦片同坐标系）
- 全球一级行政区（州/省/都道府县等）：Natural Earth 50m admin-1（public domain）
  中国部分剔除，改用上面的地级市细粒度。
简化：Douglas-Peucker（容差约 0.004°≈400m）+ 坐标保留 3 位小数。
输出紧凑数组：[id, 名称, 国家, 中心经度, 中心纬度, [minLng,minLat,maxLng,maxLat], polys]
polys = [ polygon, ... ]，polygon = [ ring, ... ]，ring = [lng,lat,lng,lat,...]
"""
import json, math, os, sys, urllib.request

OUT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets", "city-data.js")
CACHE = "/tmp/city-data-cache"
os.makedirs(CACHE, exist_ok=True)

def fetch(url, name):
    path = os.path.join(CACHE, name)
    if os.path.exists(path) and os.path.getsize(path) > 1000:
        return json.load(open(path, encoding="utf-8"))
    req = urllib.request.Request(url, headers={"User-Agent": "footprint-map city-data builder"})
    data = urllib.request.urlopen(req, timeout=60).read()
    open(path, "wb").write(data)
    return json.loads(data.decode("utf-8"))

# ---- GCJ-02 -> WGS-84 迭代反算 ----
_A = 6378245.0; _EE = 0.00669342162296594323
def _out(lng, lat): return not (72.004 <= lng <= 137.8347 and 0.8293 <= lat <= 55.8271)
def _tlat(x, y):
    r = -100 + 2*x + 3*y + 0.2*y*y + 0.1*x*y + 0.2*math.sqrt(abs(x))
    r += (20*math.sin(6*x*math.pi) + 20*math.sin(2*x*math.pi)) * 2/3
    r += (20*math.sin(y*math.pi) + 40*math.sin(y/3*math.pi)) * 2/3
    r += (160*math.sin(y/12*math.pi) + 320*math.sin(y*math.pi/30)) * 2/3
    return r
def _tlng(x, y):
    r = 300 + x + 2*y + 0.1*x*x + 0.1*x*y + 0.1*math.sqrt(abs(x))
    r += (20*math.sin(6*x*math.pi) + 20*math.sin(2*x*math.pi)) * 2/3
    r += (20*math.sin(x*math.pi) + 40*math.sin(x/3*math.pi)) * 2/3
    r += (150*math.sin(x/12*math.pi) + 300*math.sin(x/30*math.pi)) * 2/3
    return r
def _wgs2gcj(lng, lat):
    if _out(lng, lat): return lng, lat
    dlat = _tlat(lng-105, lat-35); dlng = _tlng(lng-105, lat-35)
    rad = lat/180*math.pi
    magic = 1 - _EE*math.sin(rad)**2
    dlat = dlat*180 / ((_A*(1-_EE))/(magic*math.sqrt(magic)) * math.pi)
    dlng = dlng*180 / ((_A/math.sqrt(magic))*math.cos(rad) * math.pi)
    return lng+dlng, lat+dlat
def gcj2wgs(lng, lat):
    if _out(lng, lat): return lng, lat
    w_lng, w_lat = lng, lat
    for _ in range(4):
        g_lng, g_lat = _wgs2gcj(w_lng, w_lat)
        w_lng += lng - g_lng; w_lat += lat - g_lat
    return w_lng, w_lat

# ---- Douglas-Peucker 简化 ----
def _perp(p, a, b):
    if a == b: return math.hypot(p[0]-a[0], p[1]-a[1])
    t = max(0, min(1, ((p[0]-a[0])*(b[0]-a[0]) + (p[1]-a[1])*(b[1]-a[1])) /
                   ((b[0]-a[0])**2 + (b[1]-a[1])**2)))
    return math.hypot(p[0]-(a[0]+t*(b[0]-a[0])), p[1]-(a[1]+t*(b[1]-a[1])))
def simplify(pts, tol):
    if len(pts) <= 4: return pts
    keep = [False]*len(pts); keep[0] = keep[-1] = True
    stack = [(0, len(pts)-1)]
    while stack:
        i, j = stack.pop()
        if j <= i+1: continue
        dmax, idx = 0, -1
        for k in range(i+1, j):
            d = _perp(pts[k], pts[i], pts[j])
            if d > dmax: dmax, idx = d, k
        if dmax > tol:
            keep[idx] = True; stack.append((i, idx)); stack.append((idx, j))
    return [p for p, k in zip(pts, keep) if k]

def ring_area(pts):
    s = 0
    for i in range(len(pts)-1):
        s += pts[i][0]*pts[i+1][1] - pts[i+1][0]*pts[i][1]
    return abs(s/2)

def convert_geom(geom, gcj=False, tol=0.004, min_area=0.0008):
    """GeoJSON Polygon/MultiPolygon -> 紧凑 polys（丢弃过小碎岛，保留最大块）"""
    if not geom: return []
    polys_in = [geom["coordinates"]] if geom["type"] == "Polygon" else \
               geom["coordinates"] if geom["type"] == "MultiPolygon" else []
    out = []
    for poly in polys_in:
        rings = []
        for ri, ring in enumerate(poly):
            pts = []
            for lng, lat in ring:
                if gcj: lng, lat = gcj2wgs(lng, lat)
                pts.append((round(lng, 3), round(lat, 3)))
            # 去连续重复
            pts = [p for i, p in enumerate(pts) if i == 0 or p != pts[i-1]]
            if len(pts) < 4: continue
            if ri == 0 and ring_area(pts) < min_area and len(polys_in) > 1:
                rings = None; break  # 碎岛丢弃
            pts = simplify(pts, tol)
            if len(pts) < 4: continue
            flat = []
            for lng, lat in pts: flat += [lng, lat]
            rings.append(flat)
        if rings: out.append(rings)
    if not out and polys_in:
        # 全是小岛（如澳门）：保留最大一块，容差放宽重做
        biggest = max(polys_in, key=lambda p: ring_area([(c[0], c[1]) for c in p[0]]))
        return convert_geom({"type": "Polygon", "coordinates": biggest}, gcj, tol/4, 0)
    return out

def bbox_of(polys):
    xs = []; ys = []
    for poly in polys:
        r = poly[0]
        xs += r[0::2]; ys += r[1::2]
    return [min(xs), min(ys), max(xs), max(ys)]

def center_of(polys):
    # 最大外环的质心近似（面积加权），够放白点+城市名
    best, ba = None, -1
    for poly in polys:
        r = poly[0]; a = 0; cx = 0; cy = 0
        for i in range(0, len(r)-2, 2):
            x1, y1, x2, y2 = r[i], r[i+1], r[i+2], r[i+3]
            f = x1*y2 - x2*y1; a += f; cx += (x1+x2)*f; cy += (y1+y2)*f
        if abs(a) > ba: ba, best = abs(a), (cx/(3*a) if a else r[0], cy/(3*a) if a else r[1])
    return [round(best[0], 3), round(best[1], 3)]

regions = []
districts = []  # [id, 名称, 父城市id, 中心经度, 中心纬度, bbox, polys]

def add_districts(city_adcode):
    """抓某地级市/直辖市的下级区县边界（DataV {adcode}_full）"""
    try:
        sub = fetch(f"https://geo.datav.aliyun.com/areas_v3/bound/{city_adcode}_full.json",
                    f"cn_d_{city_adcode}.json")
    except Exception as e:
        print("district fetch fail", city_adcode, e, file=sys.stderr); return
    for sf in sub.get("features", []):
        sp = sf["properties"]
        if sp.get("level") != "district": continue
        polys = convert_geom(sf["geometry"], gcj=True, tol=0.004, min_area=0.0002)
        if not polys: continue
        c = center_of(polys)
        districts.append([f"cn{sp['adcode']}", sp["name"], f"cn{city_adcode}",
                          c[0], c[1], bbox_of(polys), polys])

# ---- 中国地级市 ----
MUNI = {110000, 120000, 310000, 500000, 710000, 810000, 820000}  # 直辖市/台港澳：整块作一个城市
prov = fetch("https://geo.datav.aliyun.com/areas_v3/bound/100000_full.json", "cn_prov.json")
for f in prov["features"]:
    p = f["properties"]; ad = p.get("adcode")
    if not isinstance(ad, int): continue  # 九段线等
    if ad in MUNI:
        polys = convert_geom(f["geometry"], gcj=True)
        name = p["name"].replace("特别行政区", "").replace("省", "").rstrip("市")
        if polys:
            c = center_of(polys)
            regions.append([f"cn{ad}", name, "中国", c[0], c[1], bbox_of(polys), polys])
            add_districts(ad)
        continue
    sub = fetch(f"https://geo.datav.aliyun.com/areas_v3/bound/{ad}_full.json", f"cn_{ad}.json")
    for sf in sub["features"]:
        sp = sf["properties"]
        if sp.get("level") != "city": continue
        polys = convert_geom(sf["geometry"], gcj=True)
        if not polys: continue
        name = sp["name"]
        for suf in ("市", "地区", "自治州", "盟"):
            if name.endswith(suf) and len(name) > len(suf) + 1:
                name = name[:-len(suf)]; break
        c = center_of(polys)
        regions.append([f"cn{sp['adcode']}", name, "中国", c[0], c[1], bbox_of(polys), polys])
        add_districts(sp["adcode"])
print("china regions:", len(regions), "districts:", len(districts), file=sys.stderr)

# ---- 全球一级行政区（剔除中国） ----
ne = fetch("https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_10m_admin_1_states_provinces.geojson",
           "ne_admin1_10m.json")
n0 = len(regions)
for f in ne["features"]:
    p = f["properties"]
    if p.get("adm0_a3") in ("CHN", "TWN", "HKG", "MAC"): continue
    polys = convert_geom(f["geometry"], gcj=False, tol=0.02, min_area=0.0015)
    if not polys: continue
    name = p.get("name_zh") or p.get("name") or ""
    country = p.get("admin") or p.get("adm0_a3") or ""
    c = center_of(polys)
    rid = "w" + str(p.get("adm1_code") or f"{country}-{name}")
    regions.append([rid, name, country, c[0], c[1], bbox_of(polys), polys])
print("world regions added:", len(regions) - n0, file=sys.stderr)

js = ("/* 城市/地区行政边界：DataV 中国地级市(GCJ-02 已转 WGS-84) + Natural Earth 全球一级行政区(public domain)\n"
      "   生成脚本 tools/build-city-data.py；格式 [id,名称,国家,中心经度,中心纬度,bbox,polys] */\n"
      "window.CITY_REGIONS=" + json.dumps(regions, ensure_ascii=False, separators=(",", ":")) + ";\n"
      "window.DISTRICT_REGIONS=" + json.dumps(districts, ensure_ascii=False, separators=(",", ":")) + ";\n")
open(OUT, "w", encoding="utf-8").write(js)
print("written", OUT, len(js), "bytes, regions", len(regions), file=sys.stderr)
