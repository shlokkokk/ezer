package com.shlok.ezer.core.safety.gate

/** How a login code looks among other numbers, in the digits of any script. For a [Regex] that ignores case. */
internal object CodeNumbers {
    private const val SIGN = "[¥$€£₹]"
    private const val MONEY = "Rs\\.?|INR|USD|EUR|GBP|$SIGN"

    /** "1500 rupees", "1500 Rs" and "1500/-", but not the number in front of "Rs 1500". */
    private const val PRICED = " ?(?:rupees?|dollars?|euros?|pounds?|Rs|INR|USD|EUR|GBP)(?![a-z])(?!\\.? ?\\p{Nd})| ?$SIGN(?! ?\\p{Nd})|/-"

    /** "482 913" and "4829-1300", but not two groups of a longer number. */
    private const val IN_GROUPS = "(?<!\\p{Nd}[ -])\\p{Nd}{3,4}[ -]\\p{Nd}{3,4}(?![ -]?\\p{Nd})"

    /** Four or five digits next to four or five others are part of a card or phone number. A date may follow. */
    private const val SHORT = "(?<!\\p{Nd}{4}[ -])\\p{Nd}{4,5}(?!\\p{Nd})(?![ -](?!20[0-9]{2}-)\\p{Nd}{4,5}(?!\\p{Nd}))"

    /** In one group of its own. Neither a price nor a part of "Rs. 1,500". */
    const val CODE = "(?<!\\p{Nd})(?<!(?:$MONEY)[ \\t\\u00A0]{0,3})(?<!\\p{Nd},)($IN_GROUPS|\\p{Nd}{6,8}|$SHORT)(?!\\p{Nd})(?!$PRICED)"
}
