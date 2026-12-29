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

    private val IGNORE_KEYWORDS = listOf(
        "ma otp", "otp", "smart otp", "digital otp", "ma xac thuc",
        "dang nhap", "thiet bi la", "mat khau", "doi mat khau",
        "khuyen mai", "uu dai", "voucher", "giam gia", "quay thuong",
        "trung thuong", "cap nhat sinh trac", "chao mung", "thong bao bao tri",
        "mo tai khoan", "tich diem", "quang cao", "lai suat uu dai"
    )

    private val OUT_VERBS = listOf(
        "giam", "tru ", "bi tru", "thanh toan", "da chuyen", "chuyen di",
        "chi tieu", "rut tien", "mua hang", "giao dich thanh toan", "phi "
    )

    private val IN_VERBS = listOf(
        "tang", "cong ", "duoc cong", "nhan duoc", "nhan tien", "nhan tu",
        "hoan tien", "cashback", "tra lai", "hach toan lai", "chuyen den", "nap tien thanh cong"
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
    private val BALANCE_SEGMENT_PATTERN = Pattern.compile(
        """(?i)(?:\|\s*)?(?:SD|So\s*du|Số\s*dư|Balance|SD\s*kha\s*dung)\s*[:\-]?\s*[+\-]?\s*[\d.,]+\s*(?:VND|VNĐ|₫|đ)?"""
    )
    private val SIGNED_AMOUNT_PATTERN = Pattern.compile(
        """(?:GD|PS|Bien\s*dong|Biến\s*động|So\s*tien|Số\s*tiền)?\s*[:\-]?\s*([+\-])\s*(\d{1,3}(?:[.,]\d{3})+|\d+)\s*(?:VND|VNĐ|₫|đ)?""",
        Pattern.CASE_INSENSITIVE
    )
    private val UNSIGNED_AMOUNT_PATTERN = Pattern.compile(
        """(\d{1,3}(?:[.,]\d{3})+|\d{4,})\s*(?:VND|VNĐ|₫|đ)\b""",
        Pattern.CASE_INSENSITIVE
    )
    private val CONTENT_LABEL_PATTERN = Pattern.compile(
        """(?i)(?:ND|Noi\s*dung|Nội\s*dung|Ref|Loi\s*nhan|Lời\s*nhắn)\s*[:\-]\s*(.+)$"""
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
        notifText: String
    ): ParsedBankNotification? {
        val rawCombined = listOf(notifTitle, notifText)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" | ")
        if (rawCombined.length < 6) return null

        val normLower = stripDiacritics(rawCombined).lowercase(Locale.ROOT)
        // Strict ignore for OTP / security / promos
        if (IGNORE_KEYWORDS.any { normLower.contains(it) }) {
            // Allow genuine balance changes even if text mentions "lai" in interest
            val hasRealAmount = SIGNED_AMOUNT_PATTERN.matcher(rawCombined).find() ||
                UNSIGNED_AMOUNT_PATTERN.matcher(rawCombined).find()
            val isOtpOrPromo = normLower.contains("otp") || normLower.contains("mat khau") ||
                normLower.contains("dang nhap") || normLower.contains("voucher") ||
                normLower.contains("khuyen mai") || normLower.contains("uu dai") ||
                normLower.contains("quay thuong") || normLower.contains("bao tri")
            if (isOtpOrPromo || !hasRealAmount) return null
        }

        // Remove balance section before matching transaction amount
        val withoutBalance = BALANCE_SEGMENT_PATTERN.matcher(rawCombined).replaceAll(" ")

        var transferType: String? = null
        var amount = 0.0

        val signedMatcher = SIGNED_AMOUNT_PATTERN.matcher(withoutBalance)
        if (signedMatcher.find()) {
            val sign = signedMatcher.group(1)
            val numRaw = signedMatcher.group(2) ?: ""
            val parsedNum = parseVnNumber(numRaw)
            if (parsedNum > 0) {
                transferType = if (sign == "+") "in" else "out"
                amount = parsedNum
            }
        }

        if (amount <= 0.0) {
            val unsignedMatcher = UNSIGNED_AMOUNT_PATTERN.matcher(withoutBalance)
            if (unsignedMatcher.find()) {
                val parsedNum = parseVnNumber(unsignedMatcher.group(1) ?: "")
                if (parsedNum > 0) {
                    amount = parsedNum
                    transferType = inferDirection(normLower)
                }
            }
        }

        if (amount <= 0.0 || transferType == null) return null
        // Must look like a real transaction alert (avoid random phone numbers or dates)
        val hasCurrencyOrMarker = Regex("""(?i)(VND|VNĐ|₫|\bđ\b|\bGD\s*:|\bPS\s*:|tai\s*khoan|tài\s*khoản|bien\s*dong|biến\s*động|so\s*du|số\s*dư|thanh\s*toan|chuyen\s*tien|chuyen\s*khoan)""")
            .containsMatchIn(rawCombined)
        if (!hasCurrencyOrMarker) return null

        val refMatcher = REF_PATTERN.matcher(rawCombined)
        val referenceCode = if (refMatcher.find()) refMatcher.group(1) else null

        val contentMatcher = CONTENT_LABEL_PATTERN.matcher(rawCombined)
        val extractedContent = if (contentMatcher.find()) {
            contentMatcher.group(1)?.trim()?.take(360) ?: rawCombined.take(360)
        } else {
            notifText.trim().ifEmpty { rawCombined }.take(360)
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
            transactionDate = CashewNativeStore.nowVietnamDateTime(),
            autoIgnored = autoIgnored
        )
    }

    private fun parseVnNumber(raw: String): Double {
        val digitsOnly = raw.replace(".", "").replace(",", "").trim()
        return digitsOnly.toDoubleOrNull() ?: 0.0
    }

    private fun inferDirection(normLower: String): String? {
        if (IN_VERBS.any { normLower.contains(it) }) return "in"
        if (OUT_VERBS.any { normLower.contains(it) }) return "out"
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
