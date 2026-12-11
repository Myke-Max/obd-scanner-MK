"""Сборка resources/obdb_models.zip и resources/odometer_obdb.json для OBD Scanner из полной копии OBDb (default.json всех
репозиториев github.com/OBDb, CC BY-SA 4.0). 3.12: + 29-битные адреса (hdr из 4 знаков, pri, tst), все модели с командами.
Не берём: расширенную адресацию (eax — BMW/MINI/часть Toyota: адаптер ELM без ATCEA её не умеет), proto K-line (14230),
службы кроме 01/21/22. Запуск: python3 build_obdb.py <папка_obdb_all> <папка_resources>"""
import json, glob, os, re, sys, zipfile, collections

src, out = sys.argv[1], sys.argv[2]
files = sorted(glob.glob(os.path.join(src, "*.json")))
names = [os.path.basename(f)[:-5] for f in files]
MULTI = ["Alfa-Romeo", "Aston-Martin", "Land-Rover", "Mercedes-Benz", "Rolls-Royce", "Maruti-Suzuki"]
FIX = {"INFINITI": "Infiniti", "SEAT": "Seat", "FIAT": "Fiat", "Ram": "RAM", "Landrover": "Land Rover", "Land-Rover": "Land Rover",
       "Alfa-Romeo": "Alfa Romeo", "Aston-Martin": "Aston Martin", "Rolls-Royce": "Rolls-Royce", "Maruti-Suzuki": "Maruti",
       "Citroen": "Citroën", "DongFeng": "Dongfeng", "Mercedes-Benz": "Mercedes-Benz", "smart": "Smart",
       "VauxhallOpel": "Opel", "NissanInfiniti": "Nissan"}
# общие файлы для двух марок (OBDb): марка — первая, модель — подпись, что файл общий
SHARED = {"VauxhallOpel": "", "NissanInfiniti": ""}
makes_repo = set(n for n in names if "-" not in n) | set(MULTI)


def split(name):
    best = ""
    for m in makes_repo:
        if (name == m or name.startswith(m + "-")) and len(m) > len(best):
            best = m
    if not best:
        best = name.split("-")[0]
    model = name[len(best) + 1:].replace("-", " ") if len(name) > len(best) else ""
    if name in SHARED:
        model = SHARED[name]
    return FIX.get(best, best.replace("-", " ")), model


SIG = {"len": "l", "bix": "b", "mul": "m", "div": "v", "add": "a", "min": "mn", "max": "mx", "nullmax": "nx", "nullmin": "nn"}
index = collections.defaultdict(list)
odo = collections.defaultdict(list)
stat = collections.Counter()
EVENT = re.compile(r"event|last|ago|when|previous|before|since|at the time|recorded|stored|warning|overspeed|excess|reset|service|oil|trip|regen", re.I)
ODO_UNIT = {"kilometers": "km", "miles": "mi", "meters": "m"}

zf = zipfile.ZipFile(os.path.join(out, "obdb_models.zip"), "w", zipfile.ZIP_DEFLATED, compresslevel=9)
for f, name in zip(files, names):
    if name == "SAEJ1979":
        continue   # общий стандарт — в приложении свой файл saej1979_diesel.json
    try:
        d = json.load(open(f, encoding="utf-8"))
    except Exception as e:
        stat["битый файл"] += 1
        continue
    make, model = split(name)
    cmds = []
    for c in d.get("commands", []):
        h = c.get("hdr", "")
        svc = list(c.get("cmd", {}).keys())
        if len(svc) != 1 or svc[0] not in ("01", "21", "22"):
            stat["служба не 01/21/22"] += 1
            continue
        if "eax" in c:
            stat["расширенная адресация (eax)"] += 1
            continue
        if c.get("proto") not in (None, "15765-4-11bit"):
            stat["K-line (proto)"] += 1
            continue
        if len(h) not in (3, 4) or not re.fullmatch(r"[0-9A-Fa-f]+", h):
            stat["необычный заголовок"] += 1
            continue
        r = c.get("rax")
        if not r:
            if len(h) == 3:
                r = "%03X" % (int(h, 16) + 8)
            elif h.upper().startswith("DA"):
                r = h[2:]
            else:
                stat["29-бит без rax"] += 1
                continue
        s = svc[0]
        dd = c["cmd"][s]
        o = {"h": h.upper(), "r": r.upper(), "s": s, "d": dd.upper()}
        if len(h) == 4:
            stat["команд 29-бит"] += 1
            if c.get("pri"):
                o["pr"] = c["pri"].upper()
            if c.get("tst"):
                o["ts"] = c["tst"].upper()
        elif c.get("tst"):
            stat["11-бит с tst (не беру)"] += 1
            continue
        flt = c.get("filter")
        if flt:
            o["f"] = {k: flt[k] for k in ("from", "to", "years") if k in flt}
        g = []
        for sg in c.get("signals", []):
            fm = sg.get("fmt", {})
            if not fm.get("len") or fm["len"] > 63:
                continue
            x = {"i": sg["id"], "n": sg.get("name", ""), "p": sg.get("path", "")}
            if fm.get("unit"):
                x["u"] = fm["unit"]
            if sg.get("suggestedMetric"):
                x["sm"] = sg["suggestedMetric"]
            for k, v in SIG.items():
                if k in fm:
                    x[v] = fm[k]
            if fm.get("blsb"):
                x["le"] = 1
            if fm.get("sign"):
                x["sg"] = 1
            if isinstance(fm.get("map"), dict):
                x["map"] = {str(k): (v.get("description", v.get("value", "")) if isinstance(v, dict) else str(v)) for k, v in fm["map"].items()}
            g.append(x)
            # пробег (текущий, не «при событии»)
            nm = sg.get("name", "")
            is_odo = sg.get("suggestedMetric") == "odometer" or (re.search(r"odometer|mileage", nm, re.I) and not EVENT.search(nm))
            if is_odo and s in ("21", "22"):
                u = ODO_UNIT.get(fm.get("unit", ""))
                if fm.get("unit") == "scalar" and "cluster's unit" in nm:
                    u = "cl"
                if u:
                    e = {"h": o["h"], "r": o["r"], "s": s, "d": o["d"], "b": fm.get("bix", 0), "l": fm["len"], "u": u, "n": nm, "models": [model]}
                    for k, v in (("mul", "m"), ("div", "v"), ("add", "a")):
                        if k in fm:
                            e[v] = fm[k]
                    if fm.get("blsb"):
                        e["le"] = 1
                    for k in ("pr", "ts"):
                        if k in o:
                            e[k] = o[k]
                    key = json.dumps({k: e[k] for k in e if k != "models"}, sort_keys=True)
                    lst = odo[make]
                    for ex in lst:
                        if json.dumps({k: ex[k] for k in ex if k != "models"}, sort_keys=True) == key:
                            if model not in ex["models"]:
                                ex["models"].append(model)
                            break
                    else:
                        lst.append(e)
        if g:
            o["g"] = g
            cmds.append(o)
    if not cmds:
        stat["модель без подходящих команд"] += 1
        continue
    stat["моделей"] += 1
    stat["показателей"] += sum(len(c["g"]) for c in cmds)
    zf.writestr(name + ".json", json.dumps({"make": make, "model": model, "c": cmds}, ensure_ascii=False, separators=(",", ":")))
    index[make].append({"model": model, "file": name})

for mk in index:
    index[mk].sort(key=lambda x: x["model"])
zf.writestr("index.json", json.dumps({"source": "OBDb — github.com/OBDb (CC BY-SA 4.0)", "license": "CC BY-SA 4.0",
                                      "built": "2026-12-11", "makes": dict(sorted(index.items()))}, ensure_ascii=False))
zf.close()
json.dump({"source": "OBDb — github.com/OBDb (данные о командах пробега)", "license": "CC BY-SA 4.0", "makes": dict(sorted(odo.items()))},
          open(os.path.join(out, "odometer_obdb.json"), "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
print(dict(stat))
print("марок:", len(index), "способов пробега:", sum(len(v) for v in odo.values()), "марок с пробегом:", len(odo))
print(sorted(index.keys()))
