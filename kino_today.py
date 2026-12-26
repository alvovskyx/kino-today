"""Films airing today and tomorrow on the Vitrina TV channels -> compact JSON on stdout.
Usage: kino_today.py epg_lite.xml.gz [YYYYMMDD] [previous kino.json, its posters are reused]   (source: https://iptvx.one/epg/epg_lite.xml.gz)
       kino_today.py --selftest"""
import datetime as dt, gzip, html, json, re, sys, time, urllib.parse, urllib.request

NAMES = """Первый канал|Россия 1|Матч ТВ;Матч!;Матч|НТВ|Пятый канал;5 канал|Россия К;Культура;Россия Культура|Россия 24|Карусель|ОТР|ТВ Центр;ТВЦ|РЕН ТВ|СПАС|СТС|Домашний|ТВ-3;ТВ3|Пятница;Пятница!|Звезда;Телеканал Звезда|МИР|ТНТ|Муз-ТВ;Муз ТВ|Че;Че!|Известия|СТС Love|Ю;Ю ТВ|Солнце|Суббота;Суббота!|Телеканал 78;78 канал;78"""
norm = lambda s: re.sub(r"[^\w]", "", s.lower())
WANT = {norm(a): g.split(";")[0] for g in NAMES.split("|") for a in g.split(";")}
MSK = dt.timezone(dt.timedelta(hours=3))
KIDS = {"Карусель", "Солнце"}  # their cartoons are series blocks, not films
CARTOON_SERIES = re.compile(r"три кота|барбоскины|простоквашино|маша и медведь|машины сказки|смешарики|ми-ми-мишки|гризли и лемминги|ум и хрум", re.I)
MIN_LENGTH = {"х/ф": 60, "м/ф": 60, "д/ф": 40}  # minutes
LOOKALIKE = str.maketrans("ABCEHKMOPTXaceopxy", "АВСЕНКМОРТХасеорху")

def clean(title):
    """The guide hides Latin letters inside Russian words; real Latin words stay."""
    def word(m):
        w = m[0]
        fixed = w.translate(LOOKALIKE)
        return fixed if re.search("[а-яё]", w, re.I) and not re.search("[a-z]", fixed, re.I) else w
    title = re.sub(r"\s+", " ", re.sub(r"\w+", word, title)).strip()
    return re.sub(r"[.\s]*\bК \d+-летию\b.*$", "", title) or title  # "Чтобы помнили… К 80-летию со дня рождения ..."

def stamp(s):
    return int(dt.datetime.strptime(s, "%Y%m%d%H%M%S %z").timestamp())

def facts(desc):
    """The description ends with "СССР, 1969, боевик, история" -> (1969, "боевик")."""
    m = re.search(r"\b(19\d\d|20\d\d)(?:[-–]\d+)?((?:, [а-яё -]+)*)\.?\s*$", desc)
    if not m: return 0, ""
    return int(m[1]), next((g for g in m[2].split(", ") if g and len(g) <= 16), "")

def pick_poster(found, year):
    """The poster of a film made within a year of ours: a missing picture is better than a wrong one."""
    ok = [x for x in found if x.get("qid") in ("movie", "tvMovie", "tvMiniSeries", "video", "short") and x.get("i")
          and year and abs(x.get("y", 0) - year) <= 1]
    ok.sort(key=lambda x: abs(x["y"] - year))  # stable: the source's own order decides between equals
    return ok[0]["i"]["imageUrl"].replace("._V1_.jpg", "._V1_UY540_.jpg") if ok else ""

def add_posters(out, old):
    known = {(f["title"], f["year"]): f["poster"] for f in old if f.get("poster")}
    failures = 0
    for f in out:
        key = f["title"], f["year"]
        if key not in known and f["year"] and failures < 5:
            url = "https://v3.sg.media-imdb.com/suggestion/x/%s.json" % urllib.parse.quote(f["title"].lower().replace("/", " "))
            try:
                with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"}), timeout=10) as r:
                    known[key] = pick_poster(json.load(r).get("d", []), f["year"])
            except Exception as e:
                failures += 1; print("poster:", f["title"], repr(e), file=sys.stderr)
            time.sleep(.3)
        f["poster"] = known.get(key, "")
    print("posters: %d/%d" % (sum(bool(f["poster"]) for f in out), len(out)), file=sys.stderr)

def films(rows):
    """rows: (start, end, channel, raw title, year, genre) -> films without episodes, shorts and split halves."""
    out, last = [], {}
    for start, end, channel, raw, year, genre in sorted(rows):
        k = re.match(r"(х/ф|д/ф|м/ф)\s+", raw)
        if not k or "┊" in raw: continue
        title = clean(raw[k.end():])
        if k[1] == "м/ф" and (channel in KIDS or CARTOON_SERIES.search(title)): continue
        prev = last.get((channel, title))
        if prev and start - prev["end"] <= 45 * 60:  # interrupted by news
            prev["end"] = end; prev["year"] = prev["year"] or year
            continue
        f = dict(start=start, end=end, channel=channel, kind=k[1], title=title, year=year, genre=genre)
        last[channel, title] = f; out.append(f)
    return [f for f in out if f["end"] - f["start"] >= MIN_LENGTH[f["kind"]] * 60]

def main(path, day):
    s = gzip.open(path, "rt", encoding="utf8", errors="ignore").read()
    ids, taken = {}, set()
    for m in re.finditer(r'<channel id="([^"]+)">(.*?)</channel>', s, re.S):
        for n in re.findall(r"<display-name[^>]*>([^<]*)", m[2]):
            c = WANT.get(norm(html.unescape(n)))
            if c and c not in taken:
                ids[m[1]] = c; taken.add(c); break
    days = "|".join((dt.datetime.strptime(day, "%Y%m%d") + dt.timedelta(d)).strftime("%Y%m%d") for d in (0, 1))
    rows = []
    for m in re.finditer(r'<programme start="((?:%s)[^"]*)" stop="([^"]*)" channel="([^"]+)"[^>]*>(.*?)</programme>' % days, s, re.S):
        if m[3] not in ids: continue
        y = re.search(r"<year>(\d+)", m[4])
        d = re.search(r"<desc[^>]*>([^<]*)", m[4])
        year, genre = facts(html.unescape(d[1])) if d else (0, "")
        rows.append((stamp(m[1]), stamp(m[2]), ids[m[3]], html.unescape(re.search(r"<title[^>]*>([^<]*)", m[4])[1]), int(y[1]) if y else year, genre))
    out = films(rows)
    print("channels %d/27, missing: %s; films: %d" % (len(taken), ", ".join(sorted(set(WANT.values()) - taken)) or "none", len(out)), file=sys.stderr)
    assert len(taken) >= 20 and len(out) >= 10, "guide format changed?"
    return out

def selftest():
    h = 3600
    got = films([(0, h, "ОТР", "х/ф Я шагаю", 1963, ""), (h + 300, h + 1500, "ОТР", "х/ф Я шагаю", 0, ""), (0, 2 * h, "НТВ", "х/ф Серия ┊ 1", 0, ""),
                 (0, 2 * h, "СТС Love", "м/ф Три кота", 0, ""), (0, 600, "МИР", "х/ф Коротко", 0, ""), (9, 2 * h, "ТНТ", "Новости", 0, "")])
    assert [(f["title"], f["end"], f["year"]) for f in got] == [("Я шагаю", h + 1500, 1963)], got
    assert clean("Bозвращение в Копи Царя Сoломона") == "Возвращение в Копи Царя Соломона"
    assert clean("Клевый УLove 1+1 Matrix") == "Клевый УLove 1+1 Matrix"
    assert clean("Чтобы помнили… К 80-летию со дня рождения Леонида Филатова") == "Чтобы помнили…"
    assert facts("Реж.: А. Б. СССР, 1969, боевик, история") == (1969, "боевик") and facts("Без года") == (0, "")
    movie = lambda y, u: dict(qid="movie", y=y, i=dict(imageUrl=u + "._V1_.jpg"))
    assert pick_poster([movie(2004, "a"), movie(1982, "b"), movie(1981, "c")], 1981) == "c._V1_UY540_.jpg"
    assert pick_poster([movie(2004, "a")], 1981) == "" == pick_poster([movie(2004, "a")], 0)
    print("ok")

if __name__ == "__main__":
    if sys.argv[1] == "--selftest": selftest()
    else:
        day = sys.argv[2] if len(sys.argv) > 2 else dt.datetime.now(MSK).strftime("%Y%m%d")
        out = main(sys.argv[1], day)
        try: old = json.load(open(sys.argv[3], encoding="utf8"))
        except (IndexError, OSError, ValueError): old = []
        add_posters(out, old)
        json.dump(out, sys.stdout, ensure_ascii=False, separators=(",", ":"))
