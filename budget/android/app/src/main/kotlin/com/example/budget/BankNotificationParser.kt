package com.budget.tracker_app

import java.text.Normalizer
import java.util.Locale
import java.util.regex.Pattern

data class ParsedBankNotification(
    val gateway: String,
    val packageName: String,
    val transferType: String, // "in" or "out"
    val amount: Double,
    val content: String,
    val title: String,
    val referenceCode: String?,
    val transactionDate: String,
    val autoIgnored: Boolean
)

object BankNotificationParser {
    val SUPPORTED_BANKS: Map<String, String> = mapOf(
        "com.mbmobile" to "MBBank",
        "com.vnpay.vpbankonline" to "VPBank",
        "com.VCB" to "Vietcombank",
        "vn.com.techcombank.bb.app" to "Techcombank",
        "com.vnpay.bidv" to "BIDV",
        "mobile.acb.com.vn" to "ACB",
        "com.tpb.mb.gprsandroid" to "TPBank",
        "com.vietinbank.ipay" to "VietinBank",
        "com.vib.myvib2" to "VIB",
        "com.sacombank.ewallet" to "Sacombank",
        "io.lifestyle.plus" to "Timo",
        "com.mservice.momotransfer" to "MoMo",
        "vn.com.vng.zalopay" to "ZaloPay"
    )

    /** Never a payment alert, unless the text also carries a signed amount and a balance. */
    private val SECURITY_OR_PROMO = Regex(
        """\b(otp|ma xac thuc|dang nhap|thiet bi la|mat khau|khuyen mai|uu dai|voucher|giam gia""" +
            """|quay thuong|trung thuong|sinh trac|bao tri|quang cao)\b"""
    )

    private val OUT_VERBS = Regex(
        """\b(giam|tru|thanh toan|da chuyen|chuyen di|chuyen tien|chi tieu|rut tien|mua hang|phi)\b"""
    )

    private val IN_VERBS = Regex(
        """\b(tang|cong(?! ty)|nhan duoc|nhan tien|nhan tu|hoan tien|cashback|tra lai|hach toan lai|chuyen den|nap tien)\b"""
    )

    private val LOCAL_KEYWORD_MAP: List<Pair<List<String>, List<String>>> = listOf(
        listOf("Dining", "Ăn uống", "Cafe") to listOf(
            "HIGHLANDS", "PHUC LONG", "STARBUCKS", "KATINAT", "THE COFFEE HOUSE",
            "MIXUE", "GONG CHA", "SHOPEEFOOD", "GRABFOOD", "BEFOOD", "CAFE",
            "CA PHE", "COFFEE", "TRA SUA", "PHO", "BUN", "COM", "BANH MI",
            "LOTTERIA", "JOLLIBEE", "KFC", "WINMART", "CIRCLE K", "GS25",
            "BACH HOA XANH", "AN SANG", "AN TRUA", "AN TOI", "LAU", "NUONG"
        ),
        listOf("Transit", "Di chuyển") to listOf(
            "GRAB", "XANH SM", "XANHSM", "BEGROUP", "PETROLIMEX", "PVOIL",
            "XANG", "DO XANG", "GUI XE", "VETC", "EPASS", "TAXI", "VE XE"
        ),
        listOf("Shopping", "Mua sắm") to listOf(
            "SHOPEE", "LAZADA", "TIKTOK SHOP", "TIKTOKSHOP", "TIKI", "UNIQLO",
            "ZARA", "CELLPHONES", "THE GIOI DI DONG", "FPT SHOP", "MUA SAM",
            "QUAN AO", "MOMO", "ZALOPAY"
        ),
        listOf("Bills & Fees", "Hóa đơn") to listOf(
            "VIETTEL", "VINAPHONE", "MOBIFONE", "FPT TELECOM", "VNPT",
            "INTERNET", "WIFI", "DIEN THOAI", "ICLOUD", "BAO HIEM"
        ),
        listOf("Housing", "Tiền nhà") to listOf(
            "TIEN NHA", "PHONG TRO", "THUE NHA", "TIEN DIEN", "EVN", "TIEN NUOC"
        ),
        listOf("Entertainment", "Giải trí") to listOf(
            "CGV", "LOTTE CINEMA", "GALAXY", "NETFLIX", "SPOTIFY", "YOUTUBE",
            "STEAM", "NINTENDO", "XEM PHIM", "KARAOKE", "BIDA"
        ),
        listOf("Health", "Sức khỏe") to listOf(
            "LONG CHAU", "PHARMACITY", "AN KHANG", "NHA THUOC", "BENH VIEN",
            "NHA KHOA", "PHONG KHAM", "KHAM BENH", "THUOC", "GYM", "YOGA"
        ),
        listOf("Beauty", "Làm đẹp") to listOf(
            "CAT TOC", "BARBER", "SALON", "SPA", "HASAKI", "WATSONS", "MY PHAM"
        ),
        listOf("Work", "Công việc") to listOf(
            "CLAUDE", "OPENAI", "CHATGPT", "CURSOR", "GITHUB", "CLOUDFLARE",
            "VERCEL", "NOTION", "FIGMA", "CANVA", "DOMAIN", "HOSTING"
        ),
        listOf("Gifts", "Quà tặng") to listOf(
            "QUA TANG", "SINH NHAT", "MUNG CUOI", "LI XI", "HOA TUOI"
        ),
        listOf("Lend & Borrow", "Vay mượn") to listOf(
            "CHO VAY", "TRA NO", "MUON TIEN", "UNG TIEN", "HOAN UNG"
        ),
        listOf("Income", "Thu nhập", "Lương") to listOf(
            "LUONG", "SALARY", "PAYROLL", "THUONG", "BONUS", "HOAN TIEN",
            "CASHBACK", "HACH TOAN LAI", "LAI "
        )
    )

    private val REF_PATTERN = Pattern.compile("""\b(FT\d{8,}|MBVCB\.[A-Z0-9.]+)\b""", Pattern.CASE_INSENSITIVE)
    private const val FLAGS = Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
    private const val AMOUNT = """(\d{1,3}(?:[.,]\d{3})+|\d+)"""
    private const val CURRENCY = """\s*(?:VND|VNĐ|₫|đồng|dong|đ|d)(?![\p{L}])"""

    private val BALANCE_SEGMENT_PATTERN = Pattern.compile(
        """(?:\|\s*)?(?<!\p{L})(?:SD|So\s*du|Số\s*dư|Balance)""" +
            """(?:\s+(?:TK|kha\s*dung|khả\s*dụng|hien\s*tai|hiện\s*tại|cuoi|cuối|moi|mới|la|là|sau\s*GD))*""" +
            """\s*[:\-]?\s*[+\-]?\s*(?:\d{1,3}(?:[.,]\d{3})+|\d+)\s*(?:VND|VNĐ|₫|đ)?""",
        FLAGS
    )
    private val NUMBER = Regex("""\d[\d.,]*""")

    fun maskBalance(text: String): String =
        BALANCE_SEGMENT_PATTERN.toRegex().replace(text) { NUMBER.replace(it.value, "•••") }

    private val LABELLED_AMOUNT_PATTERN = Pattern.compile(
        """(?<!\p{L})(?:GD|PS|Bien\s*dong|Biến\s*động|So\s*tien(?:\s*GD)?|Số\s*tiền(?:\s*GD)?)\s*[:\-]?\s*([+\-])\s*$AMOUNT""",
        FLAGS
    )

    // Without a label the number must look like money, or dates (12-05-2026), masked account
    // numbers (xxx-123) and phone numbers (+8490...) would be read as amounts.
    private val SIGNED_AMOUNT_PATTERN = Pattern.compile(
        """(?<![\p{L}\d])([+\-])\s*(?:(\d{1,3}(?:[.,]\d{3})+)|(\d+)$CURRENCY)""",
        FLAGS
    )
    private val UNSIGNED_AMOUNT_PATTERN = Pattern.compile(
        """(?<![\d.,])(\d{1,3}(?:[.,]\d{3})+|\d{4,})$CURRENCY""",
        FLAGS
    )
    private val CONTENT_LABEL_PATTERN = Pattern.compile(
        """(?<!\p{L})(?:ND|Noi\s*dung|Nội\s*dung|Ref|Loi\s*nhan|Lời\s*nhắn)\s*[:\-]\s*([^|\n]+)""",
        FLAGS
    )
    private val ACCOUNT_OR_BALANCE_LINE = Regex(
        """^(tài khoản|tai khoan|TK|số dư|so du|SD)\s*:""",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val TRANSACTION_MARKER = Regex(
        """(\bvnd\b|\dvnd\b|₫|\dd\b|\bgd\s*:|\bps\s*:|tai khoan|bien dong|so du|thanh toan|chuyen tien|chuyen khoan)"""
    )

    fun stripDiacritics(input: String): String {
        val norm = Normalizer.normalize(input, Normalizer.Form.NFD)
        return norm.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace('đ', 'd')
            .replace('Đ', 'D')
    }

    fun gatewayForPackage(pkg: String): String =
        SUPPORTED_BANKS[pkg] ?: pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }

    fun parse(
        packageName: String,
        notifTitle: String,
        notifText: String,
        postedAt: Long = System.currentTimeMillis()
    ): ParsedBankNotification? {
        val rawCombined = listOf(notifTitle, notifText)
            .map { Normalizer.normalize(it, Normalizer.Form.NFC).trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" | ")
        if (rawCombined.length < 6) return null

        val normLower = stripDiacritics(rawCombined).lowercase(Locale.ROOT)
        // The balance is also an amount: remove it before looking for the payment itself
        val withoutBalance = BALANCE_SEGMENT_PATTERN.matcher(rawCombined).replaceAll(" ")
        val hasBalance = withoutBalance != rawCombined

        var transferType: String? = null
        var amount = 0.0
        val signed = findSignedAmount(withoutBalance)
        if (signed != null) {
            transferType = signed.first
            amount = signed.second
        }

        // "Mã OTP cho giao dịch 500,000VND" is not a payment, but a real balance change whose
        // message happens to say "voucher" or "hotpot" is.
        val isCertainlyBalanceChange = signed != null && hasBalance
        if (!isCertainlyBalanceChange && SECURITY_OR_PROMO.containsMatchIn(normLower)) return null

        if (signed == null) {
            val unsignedMatcher = UNSIGNED_AMOUNT_PATTERN.matcher(withoutBalance)
            if (unsignedMatcher.find()) {
                amount = parseVnNumber(unsignedMatcher.group(1) ?: "")
                transferType = inferDirection(withoutBalance)
            }
        }

        if (amount <= 0.0 || transferType == null) return null
        if (!TRANSACTION_MARKER.containsMatchIn(normLower)) return null

        val refMatcher = REF_PATTERN.matcher(rawCombined)
        val referenceCode = if (refMatcher.find()) refMatcher.group(1) else null

        val contentMatcher = CONTENT_LABEL_PATTERN.matcher(withoutBalance)
        val extractedContent = if (contentMatcher.find()) {
            contentMatcher.group(1)?.trim().orEmpty().ifEmpty { rawCombined }.take(360)
        } else {
            // Without a message label, keep the account number and balance out of the note
            notifText.lines().map { it.trim() }
                .filter { it.isNotEmpty() && !ACCOUNT_OR_BALANCE_LINE.containsMatchIn(it) }
                .joinToString(" ")
                .take(360)
        }

        val gateway = gatewayForPackage(packageName)
        val cleanedTitle = cleanTitle(extractedContent, gateway)
        val autoIgnored = isLikelyInternalTransfer(extractedContent, transferType)

        return ParsedBankNotification(
            gateway = gateway,
            packageName = packageName,
            transferType = transferType,
            amount = amount,
            content = extractedContent,
            title = cleanedTitle,
            referenceCode = referenceCode,
            transactionDate = CashewNativeStore.vietnamDateTime(postedAt),
            autoIgnored = autoIgnored
        )
    }

    private fun parseVnNumber(raw: String): Double {
        val digitsOnly = raw.replace(".", "").replace(",", "").trim()
        return digitsOnly.toDoubleOrNull() ?: 0.0
    }

    private fun findSignedAmount(text: String): Pair<String, Double>? {
        val labelled = LABELLED_AMOUNT_PATTERN.matcher(text)
        if (labelled.find()) {
            val value = parseVnNumber(labelled.group(2) ?: "")
            if (value > 0) return (if (labelled.group(1) == "+") "in" else "out") to value
        }
        val bare = SIGNED_AMOUNT_PATTERN.matcher(text)
        while (bare.find()) {
            val value = parseVnNumber(bare.group(2) ?: bare.group(3) ?: "")
            if (value > 0) return (if (bare.group(1) == "+") "in" else "out") to value
        }
        return null
    }

    /**
     * The verb closest to the amount decides. The transfer message is left out first, because
     * people write things like "quà tặng" or "công ty" there.
     */
    private fun inferDirection(text: String): String? {
        val contentStart = CONTENT_LABEL_PATTERN.matcher(text).let { if (it.find()) it.start() else text.length }
        for (part in listOf(text.substring(0, contentStart), text)) {
            val norm = stripDiacritics(part).lowercase(Locale.ROOT)
            val amountAt = UNSIGNED_AMOUNT_PATTERN.matcher(norm).let { if (it.find()) it.start() else 0 }
            fun distance(verbs: Regex): Int? =
                verbs.findAll(norm).minOfOrNull { kotlin.math.abs(it.range.first - amountAt) }
            val inDistance = distance(IN_VERBS)
            val outDistance = distance(OUT_VERBS)
            if (inDistance == null && outDistance == null) continue
            return if ((inDistance ?: Int.MAX_VALUE) < (outDistance ?: Int.MAX_VALUE)) "in" else "out"
        }
        return null
    }

    fun isLikelyInternalTransfer(content: String, transferType: String): Boolean {
        val norm = stripDiacritics(content).uppercase(Locale.ROOT)
        if (norm.contains("THUC HIEN SUPER SINH LOI")) return true
        if (norm.contains("EKASH HD") && !norm.contains("LAI")) return true
        if (transferType == "in" && norm.contains("CHUYEN KHOAN NOI BO")) return true
        return false
    }

    fun cleanTitle(content: String, gateway: String): String {
        var cleaned = content
            .replace(Regex("""(?i)\bBankAPINotify\b"""), "")
            .replace(Regex("""(?i)\bFT\d{8,}\b"""), "")
            .replace(Regex("""(?i)\bMBVCB\.[A-Z0-9.]+\b"""), "")
            .replace(Regex("""(?i)\bIBFT\b"""), "")
            .replace(Regex("""(?i)\bMBCT\b"""), "")
            .replace(Regex("""(?i)\bQR\s*-\s*"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '-', '.', ':', '/', '|')
        if (cleaned.isEmpty()) return "Chuyển khoản $gateway"
        return cleaned.replaceFirstChar { it.uppercase() }.take(80)
    }

    /**
     * Turns what the user typed in the notification into one of their categories. Accents and case
     * do not matter, part of a name is enough, and "ăn uống" or "grab" also find Dining / Transit.
     */
    fun matchTypedCategory(typed: String, categories: List<String>): String? {
        fun norm(v: String) = stripDiacritics(v).lowercase(Locale.ROOT).trim()
        val wanted = norm(typed)
        if (wanted.isEmpty()) return null
        categories.firstOrNull { norm(it) == wanted }?.let { return it }
        if (wanted.length >= 2) {
            categories.firstOrNull { norm(it).startsWith(wanted) }?.let { return it }
            categories.firstOrNull { norm(it).contains(wanted) }?.let { return it }
        }
        for ((aliases, keywords) in LOCAL_KEYWORD_MAP) {
            val hit = aliases.any { norm(it) == wanted } || keywords.any { norm(it) == wanted }
            if (!hit) continue
            categories.firstOrNull { cat -> aliases.any { norm(it) == norm(cat) } }?.let { return it }
        }
        return null
    }

    fun predictLocalCategory(
        content: String,
        transferType: String,
        availableCategories: List<String>
    ): String {
        val normUpper = stripDiacritics(content).uppercase(Locale.ROOT)
        for ((aliases, keywords) in LOCAL_KEYWORD_MAP) {
            if (keywords.any { kw ->
                    if (kw.contains(" ")) normUpper.contains(kw)
                    else Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(normUpper)
                }
            ) {
                val matched = availableCategories.firstOrNull { cat ->
                    aliases.any { alias ->
                        stripDiacritics(cat).equals(stripDiacritics(alias), ignoreCase = true)
                    }
                }
                if (matched != null) return matched
            }
        }
        if (transferType == "in") {
            return availableCategories.firstOrNull {
                val l = stripDiacritics(it).lowercase(Locale.ROOT)
                l.contains("income") || l.contains("thu nhap") || l.contains("luong")
            } ?: availableCategories.firstOrNull() ?: "Income"
        }
        return availableCategories.firstOrNull {
            val l = stripDiacritics(it).lowercase(Locale.ROOT)
            l == "khac" || l == "other" || l == "miscellaneous"
        } ?: availableCategories.firstOrNull() ?: "Khác"
    }
}
