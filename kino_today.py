"""Films airing today and tomorrow on the Vitrina TV channels -> compact JSON on stdout.
Usage: kino_today.py epg_lite.xml.gz [YYYYMMDD]   (source: https://iptvx.one/epg/epg_lite.xml.gz)
       kino_today.py --selftest"""
import datetime as dt, gzip, html, json, re, sys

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
    return re.sub(r"\s+", " ", re.sub(r"\w+", word, title)).strip()

def stamp(s):
    return int(dt.datetime.strptime(s, "%Y%m%d%H%M%S %z").timestamp())

def films(rows):
    """rows: (start, end, channel, raw title, year) -> films without episodes, shorts and split halves."""
    out, last = [], {}
    for start, end, channel, raw, year in sorted(rows):
        k = re.match(r"(х/ф|д/ф|м/ф)\s+", raw)
        if not k or "┊" in raw: continue
        title = clean(raw[k.end():])
        if k[1] == "м/ф" and (channel in KIDS or CARTOON_SERIES.search(title)): continue
        prev = last.get((channel, title))
        if prev and start - prev["end"] <= 45 * 60:  # interrupted by news
            prev["end"] = end; prev["year"] = prev["year"] or year
            continue
        f = dict(start=start, end=end, channel=channel, kind=k[1], title=title, year=year)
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
        rows.append((stamp(m[1]), stamp(m[2]), ids[m[3]], html.unescape(re.search(r"<title[^>]*>([^<]*)", m[4])[1]), int(y[1]) if y else 0))
    out = films(rows)
    print("channels %d/27, missing: %s; films: %d" % (len(taken), ", ".join(sorted(set(WANT.values()) - taken)) or "none", len(out)), file=sys.stderr)
    assert len(taken) >= 20 and len(out) >= 10, "guide format changed?"
    return out

def selftest():
    h = 3600
    got = films([(0, h, "ОТР", "х/ф Я шагаю", 1963), (h + 300, h + 1500, "ОТР", "х/ф Я шагаю", 0), (0, 2 * h, "НТВ", "х/ф Серия ┊ 1", 0),
                 (0, 2 * h, "СТС Love", "м/ф Три кота", 0), (0, 600, "МИР", "х/ф Коротко", 0), (9, 2 * h, "ТНТ", "Новости", 0)])
    assert [(f["title"], f["end"], f["year"]) for f in got] == [("Я шагаю", h + 1500, 1963)], got
    assert clean("Bозвращение в Копи Царя Сoломона") == "Возвращение в Копи Царя Соломона"
    assert clean("Клевый УLove 1+1 Matrix") == "Клевый УLove 1+1 Matrix"
    print("ok")

if __name__ == "__main__":
    if sys.argv[1] == "--selftest": selftest()
    else:
        day = sys.argv[2] if len(sys.argv) > 2 else dt.datetime.now(MSK).strftime("%Y%m%d")
        json.dump(main(sys.argv[1], day), sys.stdout, ensure_ascii=False, separators=(",", ":"))
