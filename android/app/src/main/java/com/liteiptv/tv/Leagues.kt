package com.liteiptv.tv

/**
 * Which competition a match belongs to («تابِع» sections): by the competition the guide names,
 * else by the two teams. The same catalogue as the Windows app (leagues.py). Each league has a
 * short label and a colour for its badge, drawn by the app: no logos are shipped.
 */
class League(val key: String, val name: String, val badge: String, val color: Int, names: String, teams: String) {
    var order = 0
    private val rx = if (names.isNotEmpty()) Regex(names, RegexOption.IGNORE_CASE) else null
    /** As written in the catalogue: each team's Arabic name, then its others. */
    val teamNames: List<String> = teams.split("|").filter { it.isNotEmpty() }
    val teams: Set<String> = teamNames.map { Leagues.teamKey(it) }.toSet()
    fun namedIn(text: String) = rx != null && text.isNotEmpty() && rx.containsMatchIn(text)
}

object Leagues {
    private val MARKS = Regex("\\p{M}+")
    private val DASHES = Regex("[-–—'’`.\\s]+")
    private val EXTRA = Regex("^(?:al|fc|sc|cf|afc)\\s+(?=\\S)|\\s+(?:fc|sc|cf|afc|club)$")

    /** One form for the ways guides write a team: "Al-Hilal", "Al Hilal", "Hilal SC" -> "hilal" (as iptv_core.team_key). */
    fun teamKey(name: String): String = keys[name] ?: makeKey(name).also { if (keys.size < 20_000) keys[name] = it }
    private val keys = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun makeKey(name: String): String {
        var t = java.text.Normalizer.normalize(Names.norm(name), java.text.Normalizer.Form.NFKD).replace(MARKS, "").replace(DASHES, " ").trim()
        while (true) {
            val s = EXTRA.replaceFirst(t, "")
            if (s == t || s.length < 3) return t
            t = s
        }
    }

    fun knownTeam(name: String): Boolean { val n = teamKey(name); return all.any { n in it.teams } }

    private fun L(key: String, name: String, badge: String, color: Int, names: String, teams: String) = League(key, name, badge, color, names, teams)

    val all: List<League> = listOf(
        L("sa", "دوري روشن السعودي", "روشن", 0xFF0F8A5F.toInt(),
            "روشن|الدوري السعودي|دوري المحترفين السعودي|دوري المحترفين|saudi pro league|saudi league|roshn|\\bspl\\b",
            "الهلال|al hilal|hilal|النصر|al nassr|nassr|الاتحاد|al ittihad|ittihad|الأهلي السعودي|al ahli saudi|الشباب|al shabab|الاتفاق|al ettifaq|ettifaq|التعاون|al taawoun|taawoun|الفتح|al fateh|fateh|الفيحاء|al fayha|fayha|الرائد|al raed|الخليج|al khaleej|khaleej|الرياض|al riyadh|ضمك|damac|الأخدود|al okhdood|okhdood|القادسية|al qadsiah|qadsiah|العروبة|al orobah|orobah|الخلود|al kholood|kholood|النجمة|al najma|الحزم|al hazem|hazem|الوحدة السعودي|al wehda"),
        L("sa_cup", "كأس الملك", "كأس", 0xFF0B6E4F.toInt(),
            "كأس الملك|كأس خادم الحرمين|(?<!jean )king cup|(?<!jean )king's cup|kings cup",
            ""),
        L("ucl", "دوري أبطال أوروبا", "أبطال", 0xFF1B2A6B.toInt(),
            "^(?!.*(?:\\bafc\\b|\\bcaf\\b|concacaf|آسيا|فريقيا)).*(?:دوري أبطال أوروبا|أبطال أوروبا|champions league|\\bucl\\b)",
            ""),
        L("epl", "الدوري الإنجليزي", "EPL", 0xFF4A1A6B.toInt(),
            "^(?!.*\\b(?:indian|ipl|russian|egypt\\w*|scottish|ukrain\\w*|welsh|kuwait\\w*|singapore|canadian|nigeria\\w*|ghana\\w*|kazakh\\w*|ethiopia\\w*|iraq\\w*|jordan\\w*|bahrain\\w*|cricket|darts|snooker)\\b).*(?:الدوري الإنجليزي|البريميرليغ|البريميرليج|premier league|\\bepl\\b)",
            "أرسنال|آرسنال|arsenal|تشيلسي|chelsea|ليفربول|liverpool|مانشستر سيتي|man city|manchester city|مانشستر يونايتد|man united|man utd|manchester united|توتنهام|tottenham|spurs|نيوكاسل|newcastle|أستون فيلا|aston villa|برايتون|brighton|وست هام|west ham|إيفرتون|everton|فولهام|fulham|برينتفورد|brentford|كريستال بالاس|crystal palace|وولفرهامبتون|wolverhampton|wolves|بورنموث|bournemouth|نوتنغهام فورست|nottingham forest|ليستر|leicester|ساوثهامبتون|southampton|إيبسويتش|ipswich|ليدز|leeds|بيرنلي|burnley|سندرلاند|sunderland"),
        L("laliga", "الدوري الإسباني", "LIGA", 0xFFC8102E.toInt(),
            "الدوري الإسباني|الليغا|الليجا|laliga|la liga",
            "ريال مدريد|real madrid|برشلونة|barcelona|barca|أتلتيكو مدريد|atletico madrid|atlético madrid|إشبيلية|sevilla|فالنسيا|valencia|فياريال|villarreal|ريال سوسيداد|real sociedad|أتلتيك بلباو|athletic bilbao|athletic club|ريال بيتيس|real betis|betis|جيرونا|girona|سيلتا فيغو|celta vigo|أوساسونا|osasuna|خيتافي|getafe|مايوركا|mallorca|رايو فاليكانو|rayo vallecano|ألافيس|alaves|alavés|إسبانيول|espanyol|ليغانيس|leganes|بلد الوليد|valladolid"),
        L("seriea", "الدوري الإيطالي", "SERIE A", 0xFF0A4C9A.toInt(),
            "الدوري الإيطالي|الكالتشيو|serie a",
            "يوفنتوس|juventus|ميلان|ac milan|milan|إنتر|انتر ميلان|inter|نابولي|napoli|روما|roma|لاتسيو|lazio|أتالانتا|atalanta|فيورنتينا|fiorentina|بولونيا|bologna|تورينو|torino"),
        L("bund", "الدوري الألماني", "BUNDES", 0xFFD20515.toInt(),
            "الدوري الألماني|البوندسليغا|البوندسليجا|bundesliga",
            "بايرن ميونخ|بايرن|bayern|دورتموند|dortmund|ليفركوزن|leverkusen|لايبزيغ|leipzig|فرانكفورت|frankfurt|شتوتغارت|stuttgart|فولفسبورغ|wolfsburg|غلادباخ|gladbach|فرايبورغ|freiburg"),
        L("ligue1", "الدوري الفرنسي", "L1", 0xFF11264A.toInt(),
            "الدوري الفرنسي|ligue 1",
            "باريس سان جيرمان|psg|paris saint-germain|paris sg|مارسيليا|marseille|ليون|lyon|موناكو|monaco|ليل|lille|نيس|nice|لانس|lens|رين|rennes"),
        L("uel", "الدوري الأوروبي", "UEL", 0xFFE86F00.toInt(),
            "الدوري الأوروبي|europa league|\\buel\\b|conference league|دوري المؤتمر",
            ""),
        L("afc", "دوري أبطال آسيا", "آسيا", 0xFF8A1538.toInt(),
            "أبطال آسيا|afc champions|acl elite|\\bacl\\b",
            ""),
        L("caf", "دوري أبطال أفريقيا", "أفريقيا", 0xFF1E7B4F.toInt(),
            "أبطال (?:أفريقيا|إفريقيا|افريقيا)|caf (?:women's )?champions",
            ""),
        L("qa", "دوري نجوم قطر", "قطر", 0xFF7A1E3A.toInt(),
            "دوري نجوم قطر|الدوري القطري|qatar stars|qsl",
            "السد|al sadd|الدحيل|al duhail|الريان|al rayyan|الغرافة|al gharafa|العربي القطري|al arabi|الوكرة|al wakrah"),
        L("ae", "دوري أدنوك الإماراتي", "الإمارات", 0xFFB5121B.toInt(),
            "دوري أدنوك|الدوري الإماراتي|uae pro league|adnoc",
            "العين|al ain|الجزيرة|al jazira|شباب الأهلي|shabab al ahli|الشارقة|sharjah|الوصل|al wasl|بني ياس|baniyas"),
        L("eg", "الدوري المصري", "مصر", 0xFFB8860B.toInt(),
            "الدوري المصري|egyptian premier|egypt league",
            "الزمالك|zamalek|بيراميدز|pyramids|الأهلي المصري|al ahly|الإسماعيلي|ismaily|المصري البورسعيدي"),
        L("intl", "منتخبات وبطولات دولية", "دولي", 0xFF1F6F8B.toInt(),
            "كأس العالم|world cup|تصفيات|qualifiers|كأس آسيا|asian cup|أمم أفريقيا|afcon|كأس العرب|arab cup|كأس الخليج|gulf cup|nations league|دوري الأمم|euro 20|يورو|copa america|كوبا أمريكا|ودية|friendly",
            ""),
    ).also { l -> l.forEachIndexed { i, x -> x.order = i } }

    val other = League("other", "مباريات أخرى", "", 0xFF3A3F4B.toInt(), "", "").also { it.order = all.size }

    fun byKey(k: String) = all.firstOrNull { it.key == k } ?: other

    fun of(a: String, b: String, comp: String, title: String = ""): League {
        for (text in listOf(comp, title)) all.firstOrNull { it.namedIn(text) }?.let { return it }
        val na = teamKey(a); val nb = teamKey(b)
        val la = all.filter { na in it.teams }; val lb = all.filter { nb in it.teams }
        la.firstOrNull { it in lb }?.let { return it }
        val one = la.ifEmpty { lb }
        if (one.size == 1 && (la.isEmpty() || lb.isEmpty())) return one[0]
        return other
    }
}
