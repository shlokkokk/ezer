package com.shlok.ezer.calls

import com.shlok.ezer.feature.calls.R

/** The phone app supplies the label. Exact aliases avoid treating names or button text as a category. */
enum class IncomingCallType(val title: Int, private vararg val labels: String) {
    TAKEOUT(R.string.calls_type_takeout, "Takeout", "Food delivery", "Food order", "Restaurant delivery", "Meal delivery"),
    PARCEL(R.string.calls_type_parcel, "Courier", "Parcel", "Parcel delivery", "Package delivery", "Shipping"),
    DELIVERY(R.string.calls_type_delivery, "Delivery", "Logistics", "Delivery service", "Courier or delivery"),
    SALES(R.string.calls_type_sales, "Sales", "Telemarketing", "Telemarketer", "Marketing", "Advertising", "Sales call", "Promotion"),
    BROKER(R.string.calls_type_broker, "Real estate", "Real estate agent", "Property agent", "Broker", "Agency"),
    FINANCIAL_SALES(R.string.calls_type_financial_sales, "Insurance", "Insurance sales", "Financial services", "Investment sales"),
    SPAM(R.string.calls_type_spam, "Spam", "Spam risk", "Spam call", "Nuisance call", "Robocall"),
    FRAUD(R.string.calls_type_fraud, "Fraud", "Scam", "Scam likely", "Fraud risk", "Phishing", "Scam call"),
    HIGH_RISK(R.string.calls_type_high_risk, "High risk", "High risk call", "Risky call"),
    BUSINESS(R.string.calls_type_business, "Bank", "Customer service", "Business", "Carrier", "Verified business", "Support line"),
    TRANSPORT(R.string.calls_type_transport, "Taxi", "Ride hailing", "Rideshare", "Cab");

    companion object {
        private val byLabel = entries.flatMap { type -> type.labels.map { it.lowercase() to type } }.toMap()
        private const val count = "[0-9]{1,5}\\s+(?:users?|people|persons|reports?|times)"
        private val prefix = Regex(
            "^(?:(?:this\\s+number\\s+)?(?:has\\s+been\\s+|was\\s+)?(?:marked|reported|flagged)(?:\\s+by\\s+$count)?(?:\\s+as)?" +
                "|(?:caller|number)\\s+(?:tag|label)\\s*:)\\s*:?\\s*",
            RegexOption.IGNORE_CASE,
        )
        private val suffix = Regex(
            "\\s*(?:\\(\\s*(?:$count|[^()]{1,20}\\s+(?:reports?|tags?))\\s*\\)|(?:-\\s*)?$count(?:\\s+(?:marked|reported))?)$",
            RegexOption.IGNORE_CASE,
        )
        private val bareSource = Regex("\\s*\\([^()]{1,20}\\)$")
        private val markWord = Regex("\\b(?:marked|reported|flagged|reports?)\\b", RegexOption.IGNORE_CASE)

        internal fun fromLabel(text: String, requireMark: Boolean = false): IncomingCallType? {
            if (text.length !in 2..80) return null
            val raw = text.trim()
            var word = raw.replaceFirst(prefix, "")
            repeat(2) {
                word = word.replaceFirst(suffix, "").trim()
                if (markWord.containsMatchIn(word)) word = word.replaceFirst(bareSource, "").trim()
            }
            if (requireMark && word == raw) return null
            word = word.removeSurrounding("“", "”").removeSurrounding("\"").trim().lowercase()
                .removePrefix("suspected ").removePrefix("potential ").removePrefix("likely ")
            return byLabel[word]
        }
    }
}

/** Evidence belongs to one Telecom Call. Disagreement for that call is sticky until it ends. */
internal class IncomingTypeEvidence {
    private var key: String? = null
    private val types = mutableSetOf<IncomingCallType>()

    fun accept(number: String?, displayedNumbers: Set<String>, labels: Set<IncomingCallType>): Boolean {
        val current = CallPolicy.incomingMatchKey(number) ?: return false
        if (displayedNumbers.singleOrNull() != current || labels.isEmpty()) return false
        if (key != null && key != current) return false
        key = current
        return types.addAll(labels)
    }

    fun typeFor(number: String?): IncomingCallType? =
        types.singleOrNull()?.takeIf { key == CallPolicy.incomingMatchKey(number) }
}
