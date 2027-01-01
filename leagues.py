"""Which competition a match belongs to, for the «تابِع» table: by the competition named in the
guide, else by the two teams. Each league has a short label and a colour for its badge (drawn by the
app: no logos are shipped)."""
import functools
import re

from iptv_core import team_key

# key, shown name, badge text, badge colour, words that name it, teams (Arabic and English names)
_LEAGUES = [
    ("sa", "دوري روشن السعودي", "روشن", "#0F8A5F",
     "روشن|الدوري السعودي|دوري المحترفين السعودي|دوري المحترفين|saudi pro league|saudi league|roshn|\\bspl\\b",
     "الهلال|al hilal|hilal|النصر|al nassr|nassr|الاتحاد|al ittihad|ittihad|الأهلي السعودي|al ahli saudi|الشباب|al shabab|"
     "الاتفاق|al ettifaq|ettifaq|التعاون|al taawoun|taawoun|الفتح|al fateh|fateh|الفيحاء|al fayha|fayha|الرائد|al raed|"
     "الخليج|al khaleej|khaleej|الرياض|al riyadh|ضمك|damac|الأخدود|al okhdood|okhdood|القادسية|al qadsiah|qadsiah|"
     "العروبة|al orobah|orobah|الخلود|al kholood|kholood|النجمة|al najma|الحزم|al hazem|hazem|الوحدة السعودي|al wehda"),
    ("sa_cup", "كأس الملك", "كأس", "#0B6E4F", "كأس الملك|كأس خادم الحرمين|(?<!jean )king cup|(?<!jean )king's cup|kings cup", ""),
    ("ucl", "دوري أبطال أوروبا", "أبطال", "#1B2A6B", "^(?!.*(?:\\bafc\\b|\\bcaf\\b|concacaf|آسيا|فريقيا)).*(?:دوري أبطال أوروبا|أبطال أوروبا|champions league|\\bucl\\b)", ""),
    ("epl", "الدوري الإنجليزي", "EPL", "#4A1A6B",
     "^(?!.*\\b(?:indian|ipl|russian|egypt\\w*|scottish|ukrain\\w*|welsh|kuwait\\w*|singapore|canadian|nigeria\\w*|ghana\\w*|kazakh\\w*|ethiopia\\w*|iraq\\w*|jordan\\w*|bahrain\\w*|cricket|darts|snooker)\\b).*(?:الدوري الإنجليزي|البريميرليغ|البريميرليج|premier league|\\bepl\\b)",
     "أرسنال|آرسنال|arsenal|تشيلسي|chelsea|ليفربول|liverpool|مانشستر سيتي|man city|manchester city|مانشستر يونايتد|"
     "man united|man utd|manchester united|توتنهام|tottenham|spurs|نيوكاسل|newcastle|أستون فيلا|aston villa|برايتون|brighton|"
     "وست هام|west ham|إيفرتون|everton|فولهام|fulham|برينتفورد|brentford|كريستال بالاس|crystal palace|وولفرهامبتون|"
     "wolverhampton|wolves|بورنموث|bournemouth|نوتنغهام فورست|nottingham forest|ليستر|leicester|ساوثهامبتون|southampton|"
     "إيبسويتش|ipswich|ليدز|leeds|بيرنلي|burnley|سندرلاند|sunderland"),
    ("laliga", "الدوري الإسباني", "LIGA", "#C8102E",
     "الدوري الإسباني|الليغا|الليجا|laliga|la liga",
     "ريال مدريد|real madrid|برشلونة|barcelona|barca|أتلتيكو مدريد|atletico madrid|atlético madrid|إشبيلية|sevilla|"
     "فالنسيا|valencia|فياريال|villarreal|ريال سوسيداد|real sociedad|أتلتيك بلباو|athletic bilbao|athletic club|"
     "ريال بيتيس|real betis|betis|جيرونا|girona|سيلتا فيغو|celta vigo|أوساسونا|osasuna|خيتافي|getafe|مايوركا|mallorca|"
     "رايو فاليكانو|rayo vallecano|ألافيس|alaves|alavés|إسبانيول|espanyol|ليغانيس|leganes|بلد الوليد|valladolid"),
    ("seriea", "الدوري الإيطالي", "SERIE A", "#0A4C9A",
     "الدوري الإيطالي|الكالتشيو|serie a",
     "يوفنتوس|juventus|ميلان|ac milan|milan|إنتر|انتر ميلان|inter|نابولي|napoli|روما|roma|لاتسيو|lazio|أتالانتا|atalanta|"
     "فيورنتينا|fiorentina|بولونيا|bologna|تورينو|torino"),
    ("bund", "الدوري الألماني", "BUNDES", "#D20515",
     "الدوري الألماني|البوندسليغا|البوندسليجا|bundesliga",
     "بايرن ميونخ|بايرن|bayern|دورتموند|dortmund|ليفركوزن|leverkusen|لايبزيغ|leipzig|فرانكفورت|frankfurt|شتوتغارت|stuttgart|"
     "فولفسبورغ|wolfsburg|غلادباخ|gladbach|فرايبورغ|freiburg"),
    ("ligue1", "الدوري الفرنسي", "L1", "#11264A",
     "الدوري الفرنسي|ligue 1",
     "باريس سان جيرمان|psg|paris saint-germain|paris sg|مارسيليا|marseille|ليون|lyon|موناكو|monaco|ليل|lille|نيس|nice|"
     "لانس|lens|رين|rennes"),
    ("uel", "الدوري الأوروبي", "UEL", "#E86F00", "الدوري الأوروبي|europa league|\\buel\\b|conference league|دوري المؤتمر", ""),
    ("afc", "دوري أبطال آسيا", "آسيا", "#8A1538", "أبطال آسيا|afc champions|acl elite|\\bacl\\b", ""),
    ("caf", "دوري أبطال أفريقيا", "أفريقيا", "#1E7B4F", "أبطال (?:أفريقيا|إفريقيا|افريقيا)|caf (?:women's )?champions", ""),
    ("qa", "دوري نجوم قطر", "قطر", "#7A1E3A", "دوري نجوم قطر|الدوري القطري|qatar stars|qsl",
     "السد|al sadd|الدحيل|al duhail|الريان|al rayyan|الغرافة|al gharafa|العربي القطري|al arabi|الوكرة|al wakrah"),
    ("ae", "دوري أدنوك الإماراتي", "الإمارات", "#B5121B", "دوري أدنوك|الدوري الإماراتي|uae pro league|adnoc",
     "العين|al ain|الجزيرة|al jazira|شباب الأهلي|shabab al ahli|الشارقة|sharjah|الوصل|al wasl|بني ياس|baniyas"),
    ("eg", "الدوري المصري", "مصر", "#B8860B", "الدوري المصري|egyptian premier|egypt league",
     "الزمالك|zamalek|بيراميدز|pyramids|الأهلي المصري|al ahly|الإسماعيلي|ismaily|المصري البورسعيدي"),
    ("intl", "منتخبات وبطولات دولية", "دولي", "#1F6F8B",
     "كأس العالم|world cup|تصفيات|qualifiers|كأس آسيا|asian cup|أمم أفريقيا|afcon|كأس العرب|arab cup|كأس الخليج|gulf cup|"
     "nations league|دوري الأمم|euro 20|يورو|copa america|كوبا أمريكا|ودية|friendly", ""),
]

OTHER = ("other", "مباريات أخرى", "", "#3A3F4B")


class League:
    __slots__ = ("key", "name", "badge", "color", "order", "_rx", "teams")

    def __init__(self, order, key, name, badge, color, names, teams):
        self.order, self.key, self.name, self.badge, self.color = order, key, name, badge, color
        self._rx = re.compile(names, re.I) if names else None
        self.teams = {team_key(t) for t in teams.split("|") if t} if teams else set()

    def named_in(self, text):
        return bool(self._rx and text and self._rx.search(text))


LEAGUES = [League(i, *x) for i, x in enumerate(_LEAGUES)]
OTHER_LEAGUE = League(len(LEAGUES), *OTHER, "", "")
_BY_KEY = {lg.key: lg for lg in LEAGUES + [OTHER_LEAGUE]}


def by_key(k):
    return _BY_KEY.get(k, OTHER_LEAGUE)


def _team_leagues(name):
    n = team_key(name)
    return [lg for lg in LEAGUES if n in lg.teams]


def known_team(name):
    return bool(_team_leagues(name))


@functools.lru_cache(maxsize=8192)
def league_of(a, b, comp, title=""):
    """The competition of «a × b». The guide's own words win; else the league both teams play in."""
    for text in (comp, title):
        for lg in LEAGUES:
            if lg.named_in(text):
                return lg
    la, lb = _team_leagues(a), _team_leagues(b)
    common = [lg for lg in la if lg in lb]
    if common:
        return common[0]
    one = la or lb
    if len(one) == 1 and not (la and lb):        # the other team is unknown: trust a team that is in one league only
        return one[0]
    return OTHER_LEAGUE
