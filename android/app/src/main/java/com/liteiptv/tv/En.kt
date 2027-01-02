package com.liteiptv.tv

/**
 * The English interface (V3 pages 53–55). The app is written in Arabic; with English chosen, every
 * text shown goes through [L.t] on its way to the screen (see TrText): an exact phrase, a pattern
 * for phrases with a name or number in them, or, failing both, each part between the separators.
 * Names of channels, films and programmes pass through untouched. The layout turns left to right.
 */
object L {
    @JvmStatic var en = false
    val dir: Int get() = if (en) android.view.View.LAYOUT_DIRECTION_LTR else android.view.View.LAYOUT_DIRECTION_RTL

    private val seps = listOf("\n\n", "\n", "     ·     ", "   ·   ", "  ·  ", " · ", "   •   ", "  •  ", "   /   ", "  —  ")

    fun t(s: String): String {
        if (!en || s.isEmpty() || !arabic.containsMatchIn(s)) return s
        // a name wrapped in direction marks (iso): look up what is inside, keep the marks
        if (s.length > 2 && s.first() == '\u2068' && s.last() == '\u2069' && s.count { it == '\u2068' } == 1)
            return "\u2068" + t(s.substring(1, s.length - 1)) + "\u2069"
        exact[s.trim()]?.let { return it }
        for ((re, out) in patterns) re.matchEntire(s.trim())?.let { m -> return m.groupValues.drop(1).foldIndexed(out) { i, acc, g -> acc.replace("\$${i + 1}", t(g)) } }
        for (sep in seps) if (s.contains(sep)) return s.split(sep).joinToString(sep) { t(it) }
        // a leading mark (✓, ●, ★) before a known phrase
        Regex("^([✓●★☆＋]\\s*)(.+)$").matchEntire(s)?.let { m -> exact[m.groupValues[2].trim()]?.let { return m.groupValues[1] + it } }
        return s
    }

    private val arabic = Regex("[\\u0621-\\u064a]")

    private val exact: Map<String, String> = mapOf(
        // navigation and pages
        "الرئيسية" to "Home", "مباشر" to "Live", "أفلام" to "Movies", "مسلسلات" to "Series", "تابِع" to "Follow", "تابع" to "Follow",
        "بحث" to "Search", "الحساب" to "Account", "الإعدادات" to "Settings", "البحث" to "Search", "المفضلة" to "Favorites",
        "دليل البرامج" to "Program guide", "الأفلام" to "Movies", "المسلسلات" to "Series", "القنوات" to "Channels",
        "كل القنوات" to "All channels", "كل التصنيفات" to "All categories", "التصنيفات" to "Categories", "الكل" to "All", "أهلاً" to "Welcome",
        "توقيت المباريات الحقيقي" to "Real match times", "مباريات اليوم وبكرة بتوقيتها الحقيقي" to "Today's and tomorrow's matches at their real times",
        "إعادة" to "Repeat", "نبحث…" to "Searching…", "بين الشوطين" to "Half time",
        // updating
        "تحديث التطبيق" to "App update", "ابحث عن تحديث" to "Check for updates", "عندك آخر نسخة  ✓" to "You have the latest version  ✓", "نسخة جديدة" to "New version",
        "النسخة الحالية" to "Current version", "حدّث الآن" to "Update now", "لاحقاً" to "Later", "تثبيت" to "Install", "افتح الإعدادات" to "Open settings",
        "اشتراكك ومفضلتك يبقون." to "Your subscription and favorites stay.", "ننزّل النسخة الجديدة…" to "Downloading the new version…",
        "التطبيق يفحص لحاله وينبّهك لما تنزل نسخة جديدة. اشتراكك ومفضلتك يبقون بعد التحديث." to "The app checks by itself and tells you when a new version is out. Your subscription and favorites stay.",
        "ما قدرنا ننزّل التحديث. تأكد من الإنترنت وجرّب مرة ثانية" to "We couldn't download the update. Check the internet and try again",
        "ما قدرنا نفحص التحديث. تأكد من الإنترنت" to "We couldn't check. Check the internet", "ما قدرنا نقرأ صفحة التحديث. جرّب بعد شوي" to "We couldn't read the update page. Try again shortly",
        "ملف التحديث غير مفهوم. جرّب بعد شوي" to "We couldn't read the update page. Try again shortly", "الملف ما وصل كامل. جرّب بعد كم دقيقة" to "The file did not arrive whole. Try again in a few minutes",
        "مساحة الجهاز ما تكفي للتحديث. فضّي شوي وجرّب" to "Not enough space for the update. Free some and try again", "الملف مو موقّع بمفتاح التطبيق، فما ثبّتناه" to "The file is not signed with the app's key, so we did not install it",
        "باقي خطوة وحدة (أول مرة بس): افتح الإعدادات، وفعّل LiteIPTV في «تثبيت تطبيقات غير معروفة»، ثم ارجع هنا." to "One step left (the first time only): open settings, allow LiteIPTV under “Install unknown apps”, then come back.",
        "من إعدادات الجهاز: التطبيقات ← الأمان ← مصادر غير معروفة، وفعّل LiteIPTV، ثم ارجع هنا." to "In the device settings: Apps, Security, Unknown sources: allow LiteIPTV, then come back.",
        "اضغط «تثبيت» أو «تحديث» في شاشة النظام، وبعدها افتح التطبيق. اشتراكك ومفضلتك يبقون." to "Press “Install” or “Update” on the system's screen, then open the app. Your subscription and favorites stay.",
        "ما قدرنا نفتح مثبّت النظام على هذا الجهاز" to "We couldn't open the system's installer on this device",
        // home
        "شاهد الآن" to "Watch now", "أكمل المشاهدة" to "Continue watching", "قنواتك المفضلة" to "Your favorite channels",
        "شاهدتها مؤخراً" to "Recently watched", "آخر القنوات" to "Recent channels", "أفلامك المفضلة" to "Your favorite movies",
        "مسلسلاتك المفضلة" to "Your favorite series", "من أفلامك المفضلة" to "From your favorite movies",
        "من مسلسلاتك المفضلة" to "From your favorite series", "قناة مباشرة" to "Live channel",
        "اختر قناة من «مباشر» أو فيلم من «أفلام»، وبتلقاها هنا المرة الجاية" to "Pick a channel in Live or a movie in Movies and you will find it here next time",
        "حاول مرة ثانية" to "Try again", "معاينة" to "Preview", "يُعرض الآن" to "On now", "الحين" to "Now",
        "نتصل بمزوّدك ونحمّل قائمة القنوات…" to "Connecting to your provider and loading the channel list…",
        "أول مرة بس تاخذ وقت، بعدها تفتح من الجهاز مباشرة" to "Only the first time takes a while; after that it opens from the device",
        // live
        "جاري تحميل القنوات…" to "Loading channels…", "ما شاهدت شي للحين" to "Nothing watched yet", "ما فيه قنوات هنا" to "No channels here",
        "ما عندك قنوات مفضلة." to "You have no favorite channels.", "وقف على قناة واضغط زر القائمة ☰" to "Stop on a channel and press the menu key ☰",
        "اضغط OK للمحاولة مرة ثانية" to "Press OK to try again", "ما قدرنا نحمّل القنوات." to "We couldn't load the channels.",
        "ما قدرنا نحمّل القنوات" to "We couldn't load the channels", "ما لقينا القناة في قائمتك" to "That channel isn't in your list",
        "إزالة القناة من المفضلة؟" to "Remove the channel from favorites?", "المفضلة" to "Favorites", "★ المفضلة" to "★ Favorites",
        // movies and series
        "جاري تحميل الأفلام…" to "Loading movies…", "جاري تحميل المسلسلات…" to "Loading series…", "ما فيه شي هنا" to "Nothing here",
        "جاري التحميل…" to "Loading…", "الحلقات" to "Episodes", "من البداية" to "From the beginning", "تشغيل" to "Play",
        "إضافة للمفضلة" to "Add to favorites", "✓ في المفضلة" to "✓ In favorites", "ما قدرنا نحمّلها." to "We couldn't load them.",
        "ما قدرنا نجيب الحلقات. ارجع وجرّب مرة ثانية" to "We couldn't get the episodes. Go back and try again",
        "ما فيه حلقات لهذا المسلسل عند المزوّد" to "The provider has no episodes for this series", "فيلم" to "Movie", "مسلسل" to "Series", "قناة" to "Channel",
        // favorites
        "إزالة من المفضلة" to "Remove from favorites", "تغيير الترتيب" to "Change order", "المفضلة فارغة" to "Favorites is empty",
        "اختر نجمة المفضلة من المشغّل أو اضغط ☰ على أي قناة لتجد قنواتك هنا." to "Star a channel in the player or press ☰ on any channel to find it here.",
        "افتح أي فيلم واضغط «إضافة للمفضلة» ليظهر هنا." to "Open any movie and press “Add to favorites” to see it here.",
        "افتح أي مسلسل واضغط «إضافة للمفضلة» ليظهر هنا." to "Open any series and press “Add to favorites” to see it here.",
        "تصفّح القنوات" to "Browse channels", "تصفّح الأفلام" to "Browse movies", "تصفّح المسلسلات" to "Browse series",
        "إزالة" to "Remove", "إلغاء" to "Cancel", "تحتاج عنصرين على الأقل لتغيير الترتيب" to "You need at least two items to reorder",
        "✓  حفظنا الترتيب" to "✓  Order saved",
        // follow
        "دوريات اليوم" to "Today's leagues", "اختر الدوري لعرض مبارياته المنقولة اليوم" to "Pick a league to see its matches on your channels today",
        "لا توجد مباريات منقولة اليوم" to "No matches on your channels today", "العودة إلى البث" to "Back to live TV",
        "محفوظاتي" to "Saved", "ابحث عن فريق" to "Find a team", "اكتب اسم فريقك" to "Type your team's name",
        "مباراة وحدة" to "One match", "مباراتان" to "Two matches", "● مباشر" to "● Live", "قناتان متاحتان" to "Two channels",
        "✓ محفوظ" to "✓ Saved", "حفظ" to "Save", "حفظناها، وبننبهك قبلها بخمس دقائق" to "Saved. We'll remind you five minutes before",
        "شلناها من محفوظاتك" to "Removed from your saved matches", "اختر القناة الناقلة" to "Choose the channel", "اليوم" to "Today", "بكرة" to "Tomorrow",
        "أمس" to "Yesterday", "مباريات اليوم وبكرة" to "Today's and tomorrow's matches", "ما فيه مباريات لهذا الدوري" to "No matches for this league",
        "المباريات المحفوظة" to "Saved matches", "نننبهك قبل كل وحدة بخمس دقائق" to "We remind you five minutes before each one",
        "ما حفظت مباريات للحين. اختر دوري واضغط «حفظ»" to "No saved matches yet. Pick a league and press “Save”",
        "في جداول القنوات الرياضية لليوم وبكرة" to "In today's and tomorrow's sports schedules",
        "تظهر هنا الدوريات اللي تنقل قنواتك مبارياتها اليوم." to "Leagues your channels show today appear here.",
        "نجيب جداول القنوات الرياضية… المباريات تطلع هنا أول ما توصل" to "Getting the sports schedules… matches show here as they arrive",
        "«تابِع» يحتاج اشتراك Xtream: روابط M3U ما فيها جداول نقدر نقرأها" to "Follow needs an Xtream subscription: M3U links carry no schedules we can read",
        "لاحقاً" to "Later", "بدأ الحين" to "Starting now",
        // guide
        "لا يوجد جدول" to "No schedule", "انتهى" to "Ended", "انتهى هذا البرنامج" to "This program has ended",
        "محفوظة من قبل في «تابِع ← محفوظاتي»" to "Already saved in Follow → Saved", "دليل البرامج يحتاج اشتراك Xtream" to "The program guide needs an Xtream subscription",
        "قنواتك ما فيها جداول برامج" to "Your channels have no schedules",
        // player and menus
        "القنوات" to "Channels", "الجودة" to "Quality", "الصوت" to "Audio", "الترجمة" to "Subtitles", "المزيد" to "More", "بدون" to "None",
        "أبعاد الصورة" to "Picture size", "نسبة الأبعاد" to "Aspect ratio", "مؤقت النوم" to "Sleep timer", "إغلاق المشغّل" to "Close player",
        "شيلها من المفضلة" to "Remove from favorites", "أضفها للمفضلة" to "Add to favorites", "جدول البرامج" to "Schedule", "فيه إعادة" to "Catch-up",
        "خيارات التشغيل" to "Playback options", "اضغط رجوع لاستئناف المشاهدة." to "Press Back to resume watching.", "مطفي" to "Off", "إيقاف" to "Off",
        "تلقائي" to "Automatic", "حسب سرعة الإنترنت" to "By connection speed", "مسار" to "Track", "نسخة ثانية من القناة" to "Another copy of the channel",
        "هذا البث بجودة وحدة" to "This stream has one quality", "ما يعرض المزوّد غيرها" to "The provider offers no other",
        "اختر دقة ثابتة عند الحاجة." to "Pick a fixed resolution when needed.", "النسخ الثانية من نفس القناة، الأفضل أول." to "Other copies of the channel, best first.",
        "النسخة" to "Copy", "الصوت الأصلي" to "Original audio", "هذا البث فيه مسار صوت واحد." to "This stream has one audio track.",
        "تختلف المسارات حسب البث المتاح." to "Tracks depend on the stream.", "لا توجد ترجمة في هذا البث." to "This stream has no subtitles.",
        "الترجمة مطفأة على هذا البث." to "Subtitles are off for this stream.", "اختر «إيقاف» لإطفاء الترجمة على هذا البث." to "Choose “Off” to turn subtitles off for this stream.",
        "الصورة كاملة بدون قص." to "The whole picture, nothing cut.", "تمتد على الشاشة كلها." to "Stretched across the screen.", "تملأ الشاشة وتقص الأطراف." to "Fills the screen, edges cut.",
        "الأصلي" to "Original", "ملء الشاشة" to "Fill", "تكبير" to "Zoom", "طفّينا مؤقت النوم" to "Sleep timer off",
        "التشغيل يتوقف تلقائياً في الوقت المحدد." to "Playback stops at the set time.", "يوقف التشغيل بعد المدة اللي تختارها." to "Stops playback after the time you choose.",
        "نجيب الجدول…" to "Getting the schedule…", "شاهد" to "Watch", "المزوّد ما عطانا جدول لهذي القناة" to "The provider has no schedule for this channel",
        "هذي القناة ما فيها إعادة عند المزوّد" to "No catch-up for this channel", "المزوّد ما يحتفظ بهذا البرنامج" to "The provider doesn't keep this program",
        "إيقاف مؤقت" to "Paused", "موقوف" to "Paused", "انقطع الاتصال" to "Connection lost", "تعذّر التشغيل" to "Can't play",
        "إعادة المحاولة" to "Try again", "انقطع الاتصال. تحقق من اتصال الجهاز بالإنترنت" to "Connection lost. Check the device's internet connection",
        "أعلى / أسفل: قناة ثانية" to "Up / Down: another channel", "OK: حاول مرة ثانية" to "OK: try again", "☰: القائمة" to "☰: menu",
        "انتهى مؤقت النوم، وقّفنا التشغيل" to "Sleep timer ended; playback stopped",
        // dialogs and states
        "تعذّر الاتصال بالمزوّد" to "Can't reach the provider", "تقدر تتصفح القوائم المحفوظة، والتشغيل يحتاج اتصال." to "You can browse the saved lists; playing needs a connection.",
        "بيانات الاشتراك" to "Subscription details", "انتهى الاشتراك" to "Subscription ended", "تغيير الاشتراك" to "Change subscription",
        "أكمل من حيث توقفت؟" to "Continue where you left off?", "متابعة المشاهدة" to "Continue watching", "اضغط رجوع مرة ثانية للخروج" to "Press Back again to leave",
        "رجوع" to "Back", "تم، كمّل" to "OK, continue", "البرنامج علّق آخر مرة" to "The app froze last time", "صار خطأ آخر مرة" to "Something went wrong last time",
        "البرنامج انقفل آخر مرة" to "The app closed unexpectedly last time",
        "صوّر الرمز بجوالك وأرسله، فيه سبب المشكلة بالضبط. ما فيه أي معلومات عن اشتراكك." to "Photograph the code with your phone and send it; it says exactly what went wrong. It holds nothing about your subscription.",
        // sign-in
        "بانتظار الربط…" to "Waiting for your phone…", "اسم القائمة" to "List name", "اشتراكي" to "My subscription", "رابط الخادم" to "Server address",
        "اسم المستخدم" to "Username", "كلمة المرور" to "Password", "أدخل البيانات التي استلمتها من مزوّد الخدمة." to "Enter the details your provider gave you.",
        "إضافة اشتراك" to "Add subscription", "أضف اشتراكك" to "Add your subscription",
        "امسح الرمز بكاميرا الجوال، ثم أدخل بيانات اشتراكك على الهاتف." to "Scan the code with your phone's camera, then enter your subscription on the phone.",
        "إدخال البيانات يدويًا" to "Enter details manually", "إضافة الاشتراك" to "Add subscription", "انتهت صلاحية الرمز" to "The code has expired",
        "أنشئ رمزًا جديدًا لمتابعة الربط من جوالك." to "Make a new code to continue from your phone.", "تحديث الرمز" to "New code",
        "الرابط لازم يبدأ بـ http:// أو https://" to "The link must start with http:// or https://", "اكتب رابط الخادم واسم المستخدم" to "Type the server address and username",
        "جاري الاتصال…" to "Connecting…", "جاري الاتصال بالمزوّد…" to "Connecting to your provider…",
        "أضفه من جوالك" to "Add it from your phone", "صوّر الرمز بكاميرا الجوال واكتب معلوماتك هناك" to "Scan the code with your phone and type your details there",
        "الجوال والتلفزيون لازم يكونون على نفس الواي فاي" to "The phone and TV must be on the same Wi-Fi", "ننتظر جوالك…" to "Waiting for your phone…",
        "وصلت المعلومات من الجوال، نتحقق…" to "Details received from the phone, checking…",
        "التلفزيون مو متصل بشبكة البيت. وصّله بالواي فاي وارجع لهذي الصفحة" to "The TV isn't on your home network. Connect it to Wi-Fi and come back here",
        // search
        "نتائج البحث" to "Results", "اكتب اسم قناة أو فيلم أو مسلسل" to "Type a channel, movie or series name", "تعديل البحث" to "Edit search",
        "ابحث عن قناة أو فيلم أو مسلسل" to "Search channels, movies or series", "مسافة" to "Space", "حذف" to "Delete", "ع" to "عربي",
        "نحمّل القوائم عشان نبحث فيها…" to "Loading the lists to search them…", "لم نجد نتائج" to "No results",
        "جرّب كتابة اسم القناة أو جزء من عنوان البرنامج." to "Try a channel name or part of a program title.",
        // settings
        "المظهر" to "Appearance", "التشغيل" to "Playback", "الاتصال" to "Connection", "سجل المشاكل" to "Problem log", "وضع الأداء" to "Performance mode",
        "تقليل الحركة" to "Reduce motion", "مفعّل" to "On", "مفعّل (وضع خفيف)" to "On (light mode)", "مطفّى" to "Off", "اللغة" to "Language",
        "العربية" to "Arabic", "يفتح التطبيق على" to "Opens on", "شغّال" to "On", "اللغة المفضّلة" to "Preferred language", "لغة البث الأصلية" to "Stream's own language",
        "إظهار الترجمة" to "Show subtitles", "مفعّلة" to "On", "مطفّاة" to "Off", "حالة الشبكة" to "Network", "متصل" to "Connected", "غير متصل" to "Offline",
        "آخر تحديث للقوائم" to "Lists last updated", "فحص الاتصال" to "Test connection", "اضغط للفحص" to "Press to test", "حدّث القوائم الحين" to "Update lists now",
        "القوائم تتحدّث لحالها في الخلفية كل 12 ساعة، وبهدوء وأنت تشاهد." to "Lists update by themselves in the background every 12 hours, quietly while you watch.",
        "القناة اللي تشغّلها تتذكر نسختها وأبعادها." to "Each channel remembers its copy and picture size.",
        "لو البث فيه أكثر من صوت، يختار هذي اللغة أول. وتقدر تغيّرها من زر «الصوت» في المشغّل." to "When a stream has several audio tracks this language plays first. Change it with Audio in the player.",
        "هذا يبدأ من البث الجاي. أغلب القنوات المباشرة ما فيها ترجمة." to "This applies from the next stream. Most live channels have no subtitles.",
        "الاشتراك الحالي" to "Current subscription", "إدارة الاشتراكات" to "Manage subscriptions", "أضف اشتراك" to "Add subscription",
        "رمز QR أو يدوياً" to "QR code or manually", "تسجيل الخروج" to "Sign out", "تسجّل خروج؟" to "Sign out?", "سجّل خروج" to "Sign out",
        "بنرجع لشاشة الدخول، واشتراكك يبقى محفوظ في «بدّل إلى»." to "We'll go back to sign-in; your subscription stays saved.",
        "يمكنك تغيير قائمة القنوات أو إضافة اشتراك آخر من «إدارة الاشتراكات»." to "Change the channel list or add another subscription in Manage subscriptions.",
        "مسح السجل" to "Clear log", "تمسح السجل؟" to "Clear the log?", "تنشال كل المشاكل المحفوظة من هذا الجهاز." to "All saved problems will be removed from this device.",
        "مسح" to "Clear", "ما فيه مشاكل محفوظة." to "No saved problems.", "نفحص…" to "Testing…", "نشط  ✓" to "Active  ✓", "غير نشط" to "Inactive",
        "تاريخ الانتهاء غير معروف" to "Expiry unknown", "تفعيل" to "Activate", "تبدّل الاشتراك؟" to "Switch subscription?", "تعديل البيانات" to "Edit details",
        "تزيل الاشتراك النشط؟" to "Remove the active subscription?", "بنرجع لشاشة الدخول، وتقدر تضيفه مرة ثانية." to "We'll go back to sign-in; you can add it again.",
        "ينشال من القائمة، وتقدر تضيفه مرة ثانية." to "It leaves the list; you can add it again.", "رابط M3U" to "M3U link", "خفيف" to "Light", "متوسط" to "Medium", "كامل" to "Full",
        "يحفظ آخر 40 مشكلة: الإغلاق المفاجئ، التعليق، والقنوات والقوائم اللي ما اشتغلت. اضغط على أي وحدة وصوّر الرمز وأرسله." to "Keeps the last 40 problems: crashes, freezes, channels and lists that failed. Open one, photograph its code and send it.",
        "الواجهة بالعربي" to "Interface in Arabic", "English" to "English",
        // library sync
        "نجهّز مكتبتك" to "Preparing your library", "بالانتظار" to "Waiting", "جاهز" to "Ready", "نتصل بالمزوّد" to "Connecting", "تعذّر" to "Failed",
        "نحمّل القوائم كاملة مرة وحدة. بعدها يفتح التطبيق على طول، والتحديثات تنزل لحالها في الخلفية." to "We load all the lists once. After that the app opens at once, and updates arrive by themselves in the background.",
        "كمّل بدونها" to "Continue without", "دقيقة" to "1 minute", "دقيقتين" to "2 minutes",
        // errors from the network and the provider
        "الاشتراك منتهي. جدّده عند المزوّد" to "The subscription has ended. Renew it with your provider",
        "اسم المستخدم أو كلمة المرور غلط" to "Wrong username or password", "المزوّد أوقف هذا الحساب. تواصل معه" to "The provider has suspended this account. Contact them",
        "القائمة فاضية أو الرابط غير صحيح" to "The list is empty or the link is wrong", "الرد من السيرفر أكبر من المعقول" to "The server's reply is unreasonably large",
        "ما لقينا السيرفر. تأكد من العنوان ومن اتصال الإنترنت" to "Server not found. Check the address and your internet connection",
        "السيرفر ما رد في الوقت. جرّب مرة ثانية" to "The server didn't answer in time. Try again",
        "ما قدرنا نتصل بالسيرفر. تأكد من العنوان ورقم المنفذ" to "We couldn't connect to the server. Check the address and port",
        "مشكلة في شهادة الأمان عند السيرفر. جرّب http بدل https" to "The server's security certificate failed. Try http instead of https",
        "انقطع الاتصال بالسيرفر. تأكد من الإنترنت وجرّب مرة ثانية" to "The connection to the server dropped. Check the internet and try again",
        "رد السيرفر غير مفهوم. تأكد من العنوان" to "The server's reply makes no sense. Check the address",
        "هذا العنوان ما يرد كسيرفر IPTV (Xtream). تأكد من عنوان السيرفر ورقم المنفذ" to "This address doesn't answer as an IPTV (Xtream) server. Check the address and port",
        "العنوان موجود بس الصفحة مو موجودة (404). تأكد من عنوان السيرفر أو رابط القائمة" to "The address exists but the page doesn't (404). Check the server address or list link",
        "القناة أو الملف مو موجود عند المزوّد (404)" to "The channel or file isn't at the provider (404)", "ما قدرنا نوصل للبث. تأكد من الإنترنت" to "We couldn't reach the stream. Check the internet",
        "البث نفسه فيه مشكلة أو بصيغة ما يدعمها الجهاز" to "The stream is broken or in a format this device can't play",
        "جهازك ما يقدر يشغّل جودة أو ترميز هذا البث. جرّب نسخة أقل جودة" to "This device can't play this stream's quality or codec. Try a lower-quality copy",
        // leagues and their badges
        "دوري روشن السعودي" to "Saudi Pro League", "كأس الملك" to "King's Cup", "دوري أبطال أوروبا" to "Champions League",
        "الدوري الإنجليزي" to "Premier League", "الدوري الإسباني" to "LaLiga", "الدوري الإيطالي" to "Serie A", "الدوري الألماني" to "Bundesliga",
        "الدوري الفرنسي" to "Ligue 1", "الدوري الأوروبي" to "Europa League", "دوري أبطال آسيا" to "AFC Champions League",
        "دوري نجوم قطر" to "Qatar Stars League", "دوري أدنوك الإماراتي" to "UAE Pro League", "الدوري المصري" to "Egyptian League",
        "منتخبات وبطولات دولية" to "International", "مباريات أخرى" to "Other matches",
        "روشن" to "ROSHN", "كأس" to "CUP", "أبطال" to "UCL", "آسيا" to "AFC", "قطر" to "QSL", "الإمارات" to "UAE", "مصر" to "EGY", "دولي" to "INTL",
        "تابِع   /   دوريات اليوم" to "Follow   /   Today's leagues",
        // today on the home page
        "صباح الخير" to "Good morning", "مساء الخير" to "Good evening", "أهم مباريات اليوم" to "Today's big matches", "ذكّرني" to "Remind me",
        "● مباشر الحين" to "● Live now", "الفجر" to "Fajr", "الشروق" to "Sunrise", "الظهر" to "Dhuhr", "العصر" to "Asr", "المغرب" to "Maghrib", "العشاء" to "Isha",
        "الرياض" to "Riyadh", "جدة" to "Jeddah", "مكة المكرمة" to "Makkah", "المدينة المنورة" to "Madinah", "الدمام" to "Dammam", "الخبر" to "Khobar",
        "الطائف" to "Taif", "أبها" to "Abha", "تبوك" to "Tabuk", "بريدة" to "Buraidah", "حائل" to "Hail", "جازان" to "Jazan", "نجران" to "Najran",
        "الأحساء" to "Al-Ahsa", "سكاكا" to "Sakaka", "ينبع" to "Yanbu", "الباحة" to "Al Baha", "عرعر" to "Arar", "الكويت" to "Kuwait City", "الدوحة" to "Doha",
        "دبي" to "Dubai", "أبوظبي" to "Abu Dhabi", "المنامة" to "Manama", "مسقط" to "Muscat", "القاهرة" to "Cairo",
        "نافورة الملك فهد" to "King Fahd's Fountain", "المسجد الحرام" to "The Grand Mosque", "المسجد النبوي" to "The Prophet's Mosque",
        "برج المملكة" to "Kingdom Centre", "جدة التاريخية" to "Historic Jeddah", "رواشين البلد" to "Al-Balad's rawasheen", "العُلا" to "AlUla",
        "قصر الفريد في الحِجر" to "Qasr al-Farid, Hegra", "عسير" to "Asir", "قرية رجال ألمع" to "Rijal Almaa village", "البحر الأحمر" to "The Red Sea",
        "الشعاب المرجانية" to "Coral reefs", "الرئيسية" to "Home", "مدينة مواقيت الصلاة" to "Prayer times city", "البطولات اللي تتابعها" to "Competitions you follow",
        "صور معالم المملكة" to "Scenes of the Kingdom", "OK يختار أو يشيل. رجوع يحفظ." to "OK picks or unpicks. Back saves.", "اختر وحدة." to "Pick one.",
        "مواقيت الصلاة بتقويم أم القرى، تنحسب في الجهاز بدون إنترنت. «أهم مباريات اليوم» في الرئيسية تعرض البطولات اللي تختارها، السعودية أول." to
            "Prayer times follow the Umm al-Qura calendar, worked out on the device without internet. “Today's big matches” on the home page shows the competitions you pick, Saudi first.",
        "السعودية: دوري روشن وكأس الملك" to "Saudi Arabia: Roshn League and King's Cup", "البطولات الأوروبية: الأبطال والدوري الأوروبي" to "European cups: Champions and Europa League",
        "إنجلترا" to "England", "إسبانيا" to "Spain", "إيطاليا" to "Italy", "ألمانيا" to "Germany", "فرنسا" to "France",
        "المنتخبات والبطولات الدولية" to "National teams and international", "آسيا: دوري أبطال آسيا" to "Asia: AFC Champions League", "قطر" to "Qatar",
        "الإمارات" to "UAE", "مصر" to "Egypt",
        "OK: تغيير المدينة" to "OK: change city", "اختر مدينتك: OK هنا أو من الإعدادات" to "Choose your city: OK here or in Settings",
        "خميس مشيط" to "Khamis Mushait", "عنيزة" to "Unaizah", "الرس" to "Ar Rass", "الجبيل" to "Jubail", "القطيف" to "Qatif", "الظهران" to "Dhahran",
        "حفر الباطن" to "Hafar Al-Batin", "الخرج" to "Al Kharj", "المجمعة" to "Majmaah", "الزلفي" to "Zulfi", "الدوادمي" to "Dawadmi",
        "وادي الدواسر" to "Wadi ad-Dawasir", "القريات" to "Qurayyat", "طريف" to "Turaif", "رفحاء" to "Rafha", "بيشة" to "Bisha", "رابغ" to "Rabigh",
        "القنفذة" to "Al Qunfudhah", "صبيا" to "Sabya", "شرورة" to "Sharurah", "العلا" to "AlUla", "الوجه" to "Al Wajh", "الأفلاج" to "Al-Aflaj",
        "ترتيب القنوات" to "Channel order", "الرياضية العربية أولاً" to "Arabic sports first", "مثل الاشتراك" to "As in the subscription",
        "الرياضية العربية أول: beIN ثم ثمانية ثم الباقي" to "Arabic sports first: beIN, then Thmanyah, then the rest", "القنوات بترتيب اشتراكك" to "Channels in your subscription's order",
        "بدون اسم" to "Untitled", "بدون تصنيف" to "Uncategorized", "هذا الرابط" to "this link",
    )

    /** Phrases with a name or number in them: the Arabic shape, its English, $1… carried over. */
    private val patterns: List<Pair<Regex, String>> = listOf(
        "ننزّل النسخة الجديدة… (\\d+)%" to "Downloading the new version… $1%", "حدّث إلى (.+)" to "Update to $1",
        "نسخة جديدة: (.+)" to "New version: $1", "تحديث LiteIPTV (.+)" to "LiteIPTV $1 update",
        "(.+) قنوات متاحة" to "$1 channels", "مواقيت الصلاة  ·  (.+)" to "Prayer times  ·  $1", "يبدأ (\\d\\d:\\d\\d)" to "Starts $1", "(\\d+) قنوات" to "$1 channels", "(\\d+) من (\\d+)" to "$1 of $2", "(\\d+) مباريات" to "$1 matches", "(\\d+) مباراة" to "$1 matches",
        "الموسم (.+)" to "Season $1", "الحلقة (.+)" to "Episode $1", "الحلقة التالية: (.+)" to "Next episode: $1",
        "وقفت عند (.+)" to "Stopped at $1", "أكمل من (.+)" to "Resume from $1", "بطولة: (.+)" to "Starring: $1",
        "الحين: (.+)" to "Now: $1", "بعدها (\\S+)  (.+)" to "Next $1  $2", "إعادة   /   (.+)" to "Catch-up   /   $1",
        "✓  أُضيفت? (.+) إلى المفضلة" to "✓  $1 added to favorites", "✓  أُزيلت? (.+) من المفضلة" to "✓  $1 removed from favorites",
        "✓  انشالت «(.+)» من المفضلة" to "✓  “$1” removed from favorites", "ستبقى قناة «(.+)» متاحة ضمن كل القنوات." to "“$1” stays in All channels.",
        "ستبقى «(.+)» متاحة ضمن (.+)." to "“$1” stays available.", "إزالة (.+) من المفضلة؟" to "Remove from favorites?",
        "يمين / يسار: انقل «(.+)»" to "Left / Right: move “$1”", "OK: تم" to "OK: done",
        "تواصل مع مزوّد الخدمة لتجديد اشتراك «(.+)»." to "Contact your provider to renew “$1”.",
        "توقفت عند الدقيقة (\\d+)" to "Stopped at minute $1", "نسخة (.+) ما اشتغلت، نجرب (.+)" to "Copy $1 didn't play; trying $2",
        "نسخة (.+)" to "Copy $1", "شغّلناها (.+)" to "Played at $1", "نشغّل نسخة (.+)، وبنتذكرها لهذي القناة" to "Playing copy $1; we'll remember it for this channel",
        "الصورة الحالية: (.+)\\. (.+)" to "Current picture: $1. $2", "مسار (\\d+)" to "Track $1", "بعد (\\d+) دقيقة" to "After $1 minutes",
        "بنوقف التشغيل بعد (\\d+) دقيقة" to "Playback will stop in $1 minutes", "باقي (.+)" to "$1 left", "جدول (.+)" to "$1 schedule",
        "البرامج اللي خلصت تقدر تشوفها من جديد \\(آخر (\\d+) يوم\\)" to "Past programs can be watched again (last $1 days)",
        "يبدأ (.*) الساعة (.+)" to "Starts $1 at $2", "يبدأ بعد (.+) · بنشغّله لك" to "Starts in $1 · we'll play it for you", "يبدأ بعد (.+)" to "Starts in $1",
        "نتائج البحث  ·  (\\d+)" to "Results  ·  $1", "ما لقينا «(.+)» لليومين الجايين" to "Nothing for “$1” in the next two days",
        "نجيب جداول القنوات الرياضية… (.+)" to "Getting the sports schedules… $1", "(\\d+) من (\\d+)" to "$1 of $2",
        "✓  بننبهك قبل «(.+)» بخمس دقائق" to "✓  We'll remind you five minutes before “$1”",
        "«(.+)» ما اشتغلت: (.+)" to "“$1” didn't play: $2", "ما فيه قناة برقم (\\d+)" to "No channel number $1",
        "نحمّل قائمة القنوات من مزوّدك…  (.+) قناة" to "Loading the channel list from your provider…  $1 channels",
        "ما قدرنا نحمّل القنوات:\\n(.+)" to "We couldn't load the channels:\n$1",
        "ينتهي في (.+)" to "Ends $1", "آخر تحديث (.+)، (.+)" to "Last updated $1, $2", "الأجهزة: (\\S+) من (\\S+)" to "Devices: $1 of $2",
        "(\\S+) من (\\S+) متصلة الحين" to "$1 of $2 connected now", "بنشغّل «(.+)» بدل الحالي." to "We'll switch to “$1”.", "تزيل «(.+)»؟" to "Remove “$1”?",
        "متصل  ·  (\\d+) ms" to "Connected  ·  $1 ms", "ما ردّ: (.+)" to "No answer: $1", "تلقائي · (.+)" to "Automatic · $1",
        "ما قدرنا نحمّل (.+): (.+)" to "We couldn't load $1: $2", "(\\d+) دقائق" to "$1 minutes", "(\\d+) دقيقة" to "$1 minutes",
        "صار خطأ: (.+)" to "Error: $1", "السيرفر رفض الطلب \\((\\d+)\\)\\..*" to "The server refused ($1). Check the username and password, that the subscription is active and within its device limit",
        "السيرفر عنده مشكلة الحين \\((\\d+)\\)\\..*" to "The server has a problem right now ($1). Try again shortly", "السيرفر رد برمز (\\d+)" to "The server answered $1",
        "السيرفر رفض التشغيل \\((.+)\\)\\..*" to "The server refused playback ($1). The subscription may have reached its device limit",
        "ما اشتغل البث \\((.+)\\)" to "The stream didn't play ($1)", "LiteIPTV (.+)  ·  يشغّل اشتراكك فقط، ما فيه محتوى من عندنا" to "LiteIPTV $1  ·  plays your subscription only; no content of ours",
        "جهازك: (.+) \\(التلقائي: (.+)\\)\\. .+" to "Your device: $1 (automatic: $2). Light mode turns off the preview behind the list, large pictures and motion, for weak devices.",
        // the most general last, so the phrases above win
        "(\\S+) الآن" to "$1 now", "(\\S+) بعد (.+)" to "$1 in $2",
    ).map { (a, b) -> Regex(a) to b }
}

/** A TextView that shows its text in the interface language (Arabic unchanged). */
class TrText(ctx: android.content.Context) : android.widget.TextView(ctx) {
    override fun setText(text: CharSequence?, type: BufferType?) {
        val t = if (L.en && text is String) L.t(text) else text
        super.setText(t, type)
    }
}
