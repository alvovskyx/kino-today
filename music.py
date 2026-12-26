"""Radio stations and fresh DJ sets -> music.json and one cover per show.
Usage: music.py out_dir [address of the previous output, used when a feed is down]
       music.py --selftest"""
import concurrent.futures, email.utils, hashlib, html, io, json, os, re, sys, time, urllib.request

# group | name | what it is | kbit/s | stream. Free official streams only.
STATIONS = """
Клубное|NTS 1|Лондон, диджеи в эфире|256|https://stream-relay-geo.ntslive.net/stream
Клубное|NTS 2|Лондон, второй эфир|256|https://stream-relay-geo.ntslive.net/stream2
Клубное|Rinse FM|Лондон, клубный андеграунд|128|https://admin.stream.rinse.fm/proxy/rinse_uk/stream
Клубное|Ibiza Global|Ибица, хаус|128|https://listenssl.ibizaglobalradio.com:8024/ibizaglobalradio.mp3
Клубное|Worldwide FM|Соул, джаз, электроника|320|https://worldwide-fm.radiocult.fm/stream
Клубное|dublab|Лос-Анджелес, эклектика|192|https://dublab.out.airtime.pro/dublab_a
Клубное|FIP Electro|Франция, электроника|192|https://icecast.radiofrance.fr/fipelectro-hifi.aac
Клубное|Beat Blender|Дип-хаус, даунтемпо|128|https://ice1.somafm.com/beatblender-128-mp3
Клубное|DEF CON Radio|Электроника для работы|256|https://ice1.somafm.com/defcon-256-mp3
Клубное|Radio Record|Танцевальные хиты|96|https://radiorecord.hostingradio.ru/rr_main96.aacp
Клубное|Record Deep|Дип-хаус|96|https://radiorecord.hostingradio.ru/deep96.aacp
Клубное|Record Megamix|Миксы без пауз|96|https://radiorecord.hostingradio.ru/mix96.aacp
Спокойное и живое|Radio Paradise|Рок и не только, вручную|320|https://stream.radioparadise.com/aac-320
Спокойное и живое|Paradise Mellow|Мягкая версия|320|https://stream.radioparadise.com/mellow-320
Спокойное и живое|Groove Salad|Эмбиент, чилаут|256|https://ice1.somafm.com/groovesalad-256-mp3
Спокойное и живое|FIP|Франция, всё подряд со вкусом|192|https://icecast.radiofrance.fr/fip-hifi.aac
Спокойное и живое|FIP Jazz|Джаз|192|https://icecast.radiofrance.fr/fipjazz-hifi.aac
Спокойное и живое|FIP Groove|Фанк, соул|192|https://icecast.radiofrance.fr/fipgroove-hifi.aac
Спокойное и живое|KEXP|Сиэтл, инди|160|https://kexp.streamguys1.com/kexp160.aac
Спокойное и живое|Fluid|Инструментальный хип-хоп|128|https://ice1.somafm.com/fluid-128-mp3
Спокойное и живое|Record Chillout|Чилаут|96|https://radiorecord.hostingradio.ru/chil96.aacp
Русские|Наше Радио|Русский рок|256|https://nashe1.hostingradio.ru/nashe-256
Русские|Rock FM|Рок-классика|256|https://nashe1.hostingradio.ru/rock-256
Русские|Радио Jazz|Джаз|128|https://nashe1.hostingradio.ru/jazz-128.mp3
Русские|Европа Плюс|Хиты|128|https://ep256.hostingradio.ru:8052/europaplus256.mp3
Русские|Серебряный дождь|Музыка и разговоры|128|https://silverrain.hostingradio.ru/silver128.mp3
Русские|Орфей|Классика|128|https://orfeyfm.hostingradio.ru:8034/orfeyfm128.mp3
Русские|Монте-Карло|Лаунж, поп|96|https://montecarlo.hostingradio.ru/montecarlo96.aacp
Русские|Relax FM|Спокойная музыка|96|https://pub0201.101.ru/stream/air/aac/64/200
Русские|Maximum|Рок, поп|96|https://maximum.hostingradio.ru/maximum96.aacp
"""
# show | style | the show's own podcast feed
SHOWS = """
Resident Advisor|Техно, хаус, эксперименты|https://ra.co/xml/podcast.xml
Defected Radio|Хаус|https://portal-api.thisisdistorted.com/xml/defected-in-the-house
Drumcode|Техно, Adam Beyer|https://drumcode.libsyn.com/rss
Resident|Прогрессив, Hernan Cattaneo|https://podcast.hernancattaneo.com/feed.xml
Toolroom Radio|Тек-хаус|https://portal-api.thisisdistorted.com/xml/toolroom-radio
Purified|Мелодик-хаус, Nora En Pure|https://portal-api.thisisdistorted.com/xml/nora-en-pure-purified-radio
Clapcast|Хаус, Claptone|https://portal-api.thisisdistorted.com/xml/clapcast
Global DJ Broadcast|Транс, Markus Schulz|https://feeds.feedburner.com/MarkusSchulzGlobalDJBroadcast
Dream Chimney|Балеарик, диско|https://feeds.soundcloud.com/users/soundcloud:users:397333/sounds.rss
Hot House Hours|Хаус|https://feeds.soundcloud.com/users/soundcloud:users:147645496/sounds.rss
Record Club|Танцевальное, Tim Vox|https://www.radiorecord.ru/rss/15794.xml
Spinnin' Sessions|Танцевальные хиты|https://www.omnycontent.com/d/playlist/b9b19302-3b34-47c9-a95a-b10100cc3818/30e02ad2-7166-4e6c-a525-b10300c40537/b5c6e171-c8fd-4afd-a685-b10300c4054a/podcast.rss
"""
PER_SHOW, MIN_MINUTES = 3, 35

def rows(text): return [line.split("|") for line in text.strip().split("\n")]

def fetch(url, limit=30_000_000):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"}), timeout=25) as r:
        return r.read(limit)

def text_of(tag, item):
    m = re.search(r"<%s(?: [^>]*)?>(.*?)</%s>" % (tag, tag), item, re.S)
    if not m: return ""
    return re.sub(r"\s+", " ", html.unescape(re.sub(r"<!\[CDATA\[(.*?)\]\]>", r"\1", m[1], flags=re.S))).strip()

def minutes(s):
    try: parts = [int(float(x)) for x in s.split(":")]
    except ValueError: return 0
    total = 0
    for p in parts: total = total * 60 + p
    return total // 60

def episodes(xml, now):
    """The newest full-length sets of a feed; some feeds announce episodes ahead of time."""
    out = []
    for item in re.findall(r"<item[ >].*?</item>", xml, re.S):
        enc = re.search(r"<enclosure[^>]*?\burl=[\"']([^\"']+)", item)
        try: date = int(email.utils.parsedate_to_datetime(text_of("pubDate", item)).timestamp())
        except (TypeError, ValueError): continue
        url = html.unescape(enc[1]) if enc else ""
        length = minutes(text_of("itunes:duration", item))
        if not url or date > now or 0 < length < MIN_MINUTES: continue
        if re.match(r"EX\.\d", text_of("title", item)): continue  # Resident Advisor's interviews
        out.append(dict(title=text_of("title", item), date=date, minutes=length, url=re.sub("^http:", "https:", url)))
    return sorted(out, key=lambda e: -e["date"])[:PER_SHOW]

def cover_address(xml):
    head = xml.split("<item", 1)[0]
    m = re.search(r"<itunes:image[^>]*?href=[\"']([^\"']+)", head) or re.search(r"<image>.*?<url>([^<]+)", head, re.S)
    return html.unescape(m[1]).strip() if m else ""

def save_cover(data, path):
    from PIL import Image
    im = Image.open(io.BytesIO(data)).convert("RGB")
    side = min(im.size); x, y = (im.width - side) // 2, (im.height - side) // 2
    im.crop((x, y, x + side, y + side)).resize((480, 480), Image.LANCZOS).save(path, quality=85)

def show(row, out_dir, old_sets, old_base):
    name, style, feed = row
    cover, xml = hashlib.sha1(feed.encode()).hexdigest()[:12], ""
    try:
        xml = fetch(feed).decode("utf8", "ignore")
        found = episodes(xml, time.time())
        assert found, "no episodes"
    except Exception as e:
        print("feed:", name, repr(e), file=sys.stderr)
        found = [{k: s[k] for k in ("title", "date", "minutes", "url")} for s in old_sets if s["show"] == name]
    for address in (cover_address(xml), old_base and "%s/cover_%s.jpg" % (old_base, cover)):
        try:
            if address: save_cover(fetch(address), os.path.join(out_dir, "cover_%s.jpg" % cover)); break
        except Exception as e: print("cover:", name, repr(e), file=sys.stderr)
    else: cover = ""
    return [dict(show=name, style=style, cover=cover, **e) for e in found]

def main(out_dir, old_base):
    try: old = json.loads(fetch(old_base + "/music.json"))["sets"] if old_base else []
    except Exception: old = []
    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        shows = list(pool.map(lambda r: show(r, out_dir, old, old_base), rows(SHOWS)))
    # the newest of every show first, then the earlier ones
    sets = [e for i in range(PER_SHOW) for e in sorted((s[i] for s in shows if len(s) > i), key=lambda e: -e["date"])]
    print("shows %d/%d, sets %d, covers %d" % (sum(map(bool, shows)), len(shows), len(sets), len({s["cover"] for s in sets} - {""})), file=sys.stderr)
    assert len(sets) >= 10, "most feeds are down?"
    stations = [dict(group=g, name=n, note=t, kbps=int(k), url=u) for g, n, t, k, u in rows(STATIONS)]
    with open(os.path.join(out_dir, "music.json"), "w", encoding="utf8") as f:
        json.dump(dict(stations=stations, sets=sets), f, ensure_ascii=False, separators=(",", ":"))

def selftest():
    item = "<item><title><![CDATA[A &amp; B]]></title><pubDate>%s</pubDate><itunes:duration>%s</itunes:duration><enclosure url=\"http://x/a?b=1&amp;c=2\"/></item>"
    day = "Mon, 21 Dec 2026 10:00:00 +0000"
    now = email.utils.parsedate_to_datetime(day).timestamp() + 9
    got = episodes(item % (day, "01:37:34") + item % (day, "300") + item % ("Thu, 31 Dec 2026 10:00:00 +0000", "7200"), now)
    assert [(e["title"], e["minutes"], e["url"]) for e in got] == [("A & B", 97, "https://x/a?b=1&c=2")], got
    assert minutes("59:55") == 59 and minutes("7249") == 120 and minutes("") == 0
    urls = [r[4] for r in rows(STATIONS)]
    assert len(urls) == len(set(urls)) and all(u.startswith("https://") for u in urls)
    print("ok")

if __name__ == "__main__":
    if sys.argv[1] == "--selftest": selftest()
    else: main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else "")
