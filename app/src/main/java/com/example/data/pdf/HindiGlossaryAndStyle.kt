package com.example.data.pdf

import java.util.regex.Pattern

/**
 * Protects story character names, ranks/classes, and monster names from being translated
 * or transliterated by ML Kit, AND softens stiff textbook Hindi output into natural,
 * everyday spoken Hindi ("aam bol chaal ki hindi").
 *
 * Uses a two-layer safety shield:
 *  1) Pre-translation token masking (longest-first word-boundary matching)
 *  2) Post-translation restoration + Devanagari transliteration rollback net
 */
object HindiGlossaryAndStyle {

    private data class GlossaryEntry(
        val canonical: String,
        val englishPattern: Regex,
        val hindiFallbacks: List<Regex> = emptyList()
    )

    // Sorted longest-first so multi-word names like "Emperor Zel" and "Devil King" match before shorter parts.
    private val glossaryEntries: List<GlossaryEntry> = listOf(
        // Multi-word character / title / monster names first
        entry(
            "Emperor Zel",
            listOf("Emperor\\s+Zel", "Emperor\\s+Zell"),
            listOf("सम्राट\\s*ज़ेल", "सम्राट\\s*जेल", "एम्परर\\s*ज़ेल", "एम्परर\\s*जेल")
        ),
        entry(
            "Devil King",
            listOf("Devil\\s+King", "Demon\\s+King"),
            listOf("डेविल\\s*किंग", "डीमन\\s*किंग", "डेमन\\s*किंग", "राक्षस\\s*राजा", "शैतान\\s*राजा", "दैत्य\\s*राजा", "दानव\\s*राजा", "असुर\\s*राजा")
        ),
        entry(
            "Giant Toad",
            listOf("Giant\\s+Toads?", "Giant\\s+Frog"),
            listOf("विशाल\\s*मेंढक", "बड़ा\\s*मेंढक", "जायंट\\s*टोड")
        ),
        entry(
            "Winter Shogun",
            listOf("Winter\\s+Shogun"),
            listOf("विंटर\\s*शोगुन")
        ),
        entry(
            "Arc-Wizard",
            listOf("Arc[\\s-]?Wizards?", "Arch[\\s-]?Wizards?"),
            listOf("आर्क[\\s-]*विज़ार्ड", "आर्क[\\s-]*विजार्ड", "महाजादूगर", "महान\\s*जादूगर", "आर्क\\s*जादूगर")
        ),
        entry(
            "ArcPriest",
            listOf("Arc[\\s-]?Priests?", "Arch[\\s-]?Priests?"),
            listOf("आर्क[\\s-]*प्रीस्ट", "आर्च[\\s-]*प्रीस्ट", "महापुजारी", "प्रधान\\s*पुजारी")
        ),

        // Characters requested by user
        entry("Megumin", listOf("Megumin"), listOf("मेगुमिन", "मेगुमीन", "मेगूमिन")),
        entry("Kazuma", listOf("Kazuma"), listOf("काज़ुमा", "काजुमा", "कज़ुमा", "कजुमा")),
        entry("Darkness", listOf("Darkness"), listOf("डार्कनेस")),
        entry("Chomusuke", listOf("Chomusuke"), listOf("चोमुसुके", "चोमुसके", "चोमुसूके", "चोमसुके")),
        entry("Mitsurugi", listOf("Mitsurugi"), listOf("मित्सुरुगी", "मित्सुरूगी", "मित्सुरगी")),
        entry("YunYun", listOf("Yun[\\s-]?Yun", "Yunyun"), listOf("युन[\\s-]*युन", "युन्यून", "यूनयून")),
        entry("Vanir", listOf("Vanir"), listOf("वानीर", "वनीर", "वानिर")),
        entry("Zesta", listOf("Zesta"), listOf("ज़ेस्टा", "जेस्टा")),
        entry("Chris", listOf("Chris"), listOf("क्रिस")),
        entry("Aqua", listOf("Aqua"), listOf("एक्वा", "अक्वा", "एक्वा़")),
        entry("Eris", listOf("Eris"), listOf("एरिस", "इरीस")),
        entry("Wiz", listOf("Wiz"), listOf("विज़", "विज")),

        // Ranks / Classes / Titles
        entry("Adventurer", listOf("Adventurers?"), listOf("एडवेंचरर", "एडवेंचरर्स", "साहसी\\s*व्यक्ति", "साहसिक")),
        entry("Crusader", listOf("Crusaders?"), listOf("क्रूसेडर", "क्रुसेडर", "धर्मयोद्धा")),
        entry("Lich", listOf("Lich", "Liches"), listOf("लिच")),
        entry("Devil", listOf("Devils?"), listOf("डेविल", "शैतान")),
        entry("Demon", listOf("Demons?"), listOf("डेमन", "डीमन", "दानव", "राक्षस")),

        // Monsters requested by user + common fantasy monsters
        entry("slime", listOf("Slimes?"), listOf("स्लाइम", "स्लाईम", "कीचड़\\s*राक्षस")),
        entry("goblin", listOf("Goblins?"), listOf("गोब्लिन", "गॉब्लिन", "गोबलिन")),
        entry("orc", listOf("Orcs?"), listOf("ओर्क", "ऑर्क", "ओर्क्स", "ऑर्क्स")),
        entry("kobold", listOf("Kobolds?"), listOf("कोबोल्ड")),
        entry("ogre", listOf("Ogres?"), listOf("ओग्रे", "ओगर")),
        entry("troll", listOf("Trolls?"), listOf("ट्रोल", "ट्रॉल")),
        entry("skeleton", listOf("Skeletons?"), listOf("स्केलेटन", "कंकाल\\s*सैनिक")),
        entry("zombie", listOf("Zombies?"), listOf("ज़ॉम्बी", "ज़ोंबी", "जोम्बी", "जॉम्बी")),
        entry("dragon", listOf("Dragons?"), listOf("ड्रैगन", "ड्रेगन")),
        entry("wyvern", listOf("Wyverns?"), listOf("वाइवर्न", "वायवर्न")),
        entry("griffin", listOf("Griffins?"), listOf("ग्रिफिन")),
        entry("gargoyle", listOf("Gargoyles?"), listOf("गारगॉयल", "गार्गॉयल")),
        entry("golem", listOf("Golems?"), listOf("गोलेम", "गॉलेम")),
        entry("undead", listOf("Undead"), listOf("अनडेड")),
        entry("succubus", listOf("Succubus", "Succubi"), listOf("सक्यूबस", "सकुबस")),
        entry("incubus", listOf("Incubus"), listOf("इनक्यूबस")),
        entry("dullahan", listOf("Dullahans?"), listOf("डुलहान", "दुल्हान")),
        entry("manticore", listOf("Manticores?"), listOf("मैंटिकोर")),
        entry("chimera", listOf("Chimeras?"), listOf("काइमेरा")),
        entry("cerberus", listOf("Cerberus"), listOf("सेर्बरस")),
        entry("mimic", listOf("Mimics?"), listOf("मिमिक")),
        entry("banshee", listOf("Banshees?"), listOf("बैंशी")),
        entry("wraith", listOf("Wraiths?"), listOf("रेथ")),
        entry("ghoul", listOf("Ghouls?"), listOf("घूल")),
        entry("vampire", listOf("Vampires?"), listOf("वैम्पायर", "वैंपायर")),
        entry("werewolf", listOf("Werewolves", "Werewolf"), listOf("वेअरवोल्फ", "वेयरवोल्फ")),
        entry("minotaur", listOf("Minotaurs?"), listOf("मिनोटॉर")),
        entry("hydra", listOf("Hydras?"), listOf("हाइड्रा")),
        entry("kraken", listOf("Krakens?"), listOf("क्रैकेन")),
        entry("basilisk", listOf("Basilisks?"), listOf("बेसिलिस्क")),
        entry("lizardman", listOf("Lizardmen", "Lizardman"), listOf("लिज़ार्डमैन")),
        entry("toad", listOf("Toads?"), listOf("टोड"))
    )

    // Light English pre-smoothing so ML Kit outputs friendlier everyday Hindi phrasing.
    private val englishPreReplacements: List<Pair<Regex, String>> = listOf(
        Regex("\\bperhaps\\b", RegexOption.IGNORE_CASE) to "maybe",
        Regex("\\bhowever,\\s*", RegexOption.IGNORE_CASE) to "but ",
        Regex("\\btherefore,\\s*", RegexOption.IGNORE_CASE) to "so ",
        Regex("\\bimmediately\\b", RegexOption.IGNORE_CASE) to "right away",
        Regex("\\butilize\\b", RegexOption.IGNORE_CASE) to "use",
        Regex("\\bpurchase\\b", RegexOption.IGNORE_CASE) to "buy",
        Regex("\\bcommence\\b", RegexOption.IGNORE_CASE) to "start",
        Regex("\\bterminate\\b", RegexOption.IGNORE_CASE) to "end",
        Regex("\\bconsume\\b", RegexOption.IGNORE_CASE) to "eat",
        Regex("\\bassist\\b", RegexOption.IGNORE_CASE) to "help",
        Regex("\\bapologize\\b", RegexOption.IGNORE_CASE) to "say sorry",
        Regex("\\binquire\\b", RegexOption.IGNORE_CASE) to "ask"
    )

    // Safe Shuddh/textbook Hindi -> everyday conversational ("aam bol chaal") Hindi replacements.
    // Every rule uses safe boundary lookarounds so Hindi matras and subwords are never damaged.
    private val conversationalHindiRules: List<Pair<Regex, String>> = listOf(
        hindiRule("परंतु", "लेकिन"),
        hindiRule("परन्तु", "लेकिन"),
        hindiRule("किंतु", "लेकिन"),
        hindiRule("किन्तु", "लेकिन"),
        hindiRule("अतः", "इसलिए"),
        hindiRule("यद्यपि", "हालाँकि"),
        hindiRule("तथापि", "फिर भी"),
        hindiRule("अत्यधिक", "बहुत ज़्यादा"),
        hindiRule("अत्यंत", "बहुत ज़्यादा"),
        hindiRule("शीघ्रतापूर्वक", "फटाफट"),
        hindiRule("शीघ्र ही", "जल्दी ही"),
        hindiRule("शीघ्र", "जल्दी"),
        hindiRule("तत्पश्चात", "उसके बाद"),
        hindiRule("तत्पश्चात्", "उसके बाद"),
        hindiRule("कदाचित", "शायद"),
        hindiRule("प्रारंभ", "शुरू"),
        hindiRule("प्रारम्भ", "शुरू"),
        hindiRule("समाप्त", "खत्म"),
        hindiRule("प्रतीक्षा", "इंतज़ार"),
        hindiRule("उपस्थित", "मौजूद"),
        hindiRule("क्षमा करें", "माफ़ करना"),
        hindiRule("क्षमा कीजिए", "माफ़ करना"),
        hindiRule("क्षमा", "माफ़ी"),
        hindiRule("प्रसन्नता", "खुशी"),
        hindiRule("प्रसन्न", "खुश"),
        hindiRule("क्रोधित", "गुस्से में"),
        hindiRule("क्रोध", "गुस्सा"),
        hindiRule("अद्भुत", "कमाल"),
        hindiRule("विशालकाय", "बहुत बड़ा"),
        hindiRule("विशाल", "बहुत बड़ा"),
        hindiRule("संपूर्ण", "पूरा"),
        hindiRule("सम्पूर्ण", "पूरा"),
        hindiRule("अवश्य", "ज़रूर"),
        hindiRule("यथार्थ", "सच"),
        hindiRule("स्वयं", "खुद"),
        hindiRule("सहायता", "मदद"),
        hindiRule("समस्या", "दिक्कत"),
        hindiRule("आश्चर्यचकित", "हैरान"),
        hindiRule("आश्चर्य", "हैरानी"),
        hindiRule("विचित्र", "अजीब"),
        hindiRule("भयानक", "डरावना"),
        hindiRule("भयभीत", "डरा हुआ"),
        hindiRule("मित्रों", "दोस्तों"),
        hindiRule("मित्र", "दोस्त"),
        hindiRule("शत्रुओं", "दुश्मनों"),
        hindiRule("शत्रु", "दुश्मन"),
        hindiRule("धन्यवाद", "शुक्रिया"),
        hindiRule("कृपया", "प्लीज़"),
        hindiRule("निर्दयतापूर्वक", "बेदर्दी से"),
        hindiRule("सावधानीपूर्वक", "संभलकर"),
        hindiRule("दुर्भाग्यवश", "बदकिस्मती से"),
        hindiRule("सौभाग्यवश", "अच्छी बात है कि"),
        hindiRule("प्रयत्न", "कोशिश"),
        hindiRule("प्रयास", "कोशिश"),
        hindiRule("अर्थात", "मतलब"),
        hindiRule("अर्थात्", "मतलब"),
        hindiRule("अथवा", "या"),
        hindiRule("निश्चित रूप से", "पक्का"),
        hindiRule("असमर्थ", "नहीं कर पाने वाला"),
        hindiRule("प्रतीत होता है", "लगता है"),
        hindiRule("प्रतीत हुई", "लगी"),
        hindiRule("प्रतीत हुआ", "लगा"),
        hindiRule("प्रतीति", "अहसास"),
        hindiRule("दृष्टि", "नज़र"),
        hindiRule("निर्णय", "फ़ैसला"),
        hindiRule("उत्तर दिया", "जवाब दिया"),
        hindiRule("उत्तर", "जवाब"),
        hindiRule("प्रश्न पूछा", "सवाल पूछा"),
        hindiRule("प्रश्न", "सवाल"),
        hindiRule("सत्य", "सच"),
        hindiRule("असत्य", "झूठ"),
        hindiRule("रात्रि", "रात"),
        hindiRule("दिवस", "दिन"),
        hindiRule("प्राप्त", "मिला"),
        hindiRule("भोजन", "खाना"),
        hindiRule("जल", "पानी"),
        hindiRule("व्यक्ति", "इंसान"),
        hindiRule("बालक", "लड़का"),
        hindiRule("बालिका", "लड़की"),
        hindiRule("युद्ध", "लड़ाई"),
        hindiRule("कक्ष", "कमरा"),
        hindiRule("गृह", "घर"),
        hindiRule("द्वार", "दरवाज़ा"),
        hindiRule("मार्ग", "रास्ता"),
        hindiRule("स्मित", "मुस्कान"),
        hindiRule("विश्राम", "आराम"),
        hindiRule("चिकित्सा", "इलाज"),
        hindiRule("निवास", "रहना"),
        hindiRule("कदापि नहीं", "बिल्कुल नहीं"),
        hindiRule("पुत्र", "बेटा"),
        hindiRule("पुत्री", "बेटी"),
        hindiRule("सदैव", "हमेशा"),
        hindiRule("तथा", "और"),
        hindiRule("एवं", "और")
    )

    private fun entry(
        canonical: String,
        englishForms: List<String>,
        hindiForms: List<String> = emptyList()
    ): GlossaryEntry {
        val pattern = englishForms.joinToString("|") { "(?<![A-Za-z])$it(?![A-Za-z])" }
        val hiRegexes = hindiForms.map { hf ->
            // Safe boundary around Devanagari words (not glued to another Devanagari letter/matra)
            Regex("(?<![\\u0900-\\u097F])$hf(?![\\u0900-\\u097F])")
        }
        return GlossaryEntry(
            canonical = canonical,
            englishPattern = Regex(pattern, RegexOption.IGNORE_CASE),
            hindiFallbacks = hiRegexes
        )
    }

    private fun hindiRule(formal: String, casual: String): Pair<Regex, String> {
        return Regex("(?<![\\u0900-\\u097F])${Pattern.quote(formal)}(?![\\u0900-\\u097F])") to casual
    }

    /**
     * Masks protected character, rank, and monster names before ML Kit translation.
     * Returns `(maskedEnglish, tokenToOriginalMap)`.
     */
    fun maskProtectedTerms(englishInput: String): Pair<String, Map<String, String>> {
        var working = englishInput
        englishPreReplacements.forEach { (rx, replacement) ->
            working = rx.replace(working, replacement)
        }

        val tokenMap = linkedMapOf<String, String>()
        var idx = 0

        for (entry in glossaryEntries) {
            working = entry.englishPattern.replace(working) { match ->
                val rawMatched = match.value
                // Preserve exact user-specified spelling for canonical character/title names
                val keepText = when {
                    entry.canonical.equals("YunYun", ignoreCase = true) -> "YunYun"
                    entry.canonical.equals("ArcPriest", ignoreCase = true) -> "ArcPriest"
                    entry.canonical.equals("Arc-Wizard", ignoreCase = true) -> "Arc-Wizard"
                    entry.canonical.equals("Emperor Zel", ignoreCase = true) -> "Emperor Zel"
                    entry.canonical.equals("Devil King", ignoreCase = true) -> "Devil King"
                    entry.canonical.first().isUpperCase() -> entry.canonical
                    // For monsters, preserve exact casing from original text (e.g. "Slimes" -> "Slimes" / "goblin" -> "goblin")
                    else -> rawMatched
                }
                val token = "XQZ${idx++}K"
                tokenMap[token] = keepText
                token
            }
        }
        return working to tokenMap
    }

    /**
     * Restores protected English terms, rolls back any Devanagari transliteration of glossary terms,
     * and converts stiff textbook Hindi into natural everyday conversational Hindi.
     */
    fun restoreAndNaturalize(translatedHindi: String, tokenMap: Map<String, String>): String {
        var out = translatedHindi

        // 1. Restore sentinel tokens (case-insensitive & tolerant of extra spaces around digits)
        for ((token, originalWord) in tokenMap) {
            val numberPart = token.removePrefix("XQZ").removeSuffix("K")
            val flexibleRx = Regex("XQZ\\s*$numberPart\\s*K", RegexOption.IGNORE_CASE)
            if (flexibleRx.containsMatchIn(out)) {
                out = flexibleRx.replace(out) { originalWord }
            }
            // In case ML Kit converted the digit inside the token to Devanagari digits
            val devanagariNum = numberPart.map { ch ->
                if (ch in '0'..'9') ('०' + (ch - '0')) else ch
            }.joinToString("")
            if (devanagariNum != numberPart) {
                val devRx = Regex("XQZ\\s*$devanagariNum\\s*K", RegexOption.IGNORE_CASE)
                if (devRx.containsMatchIn(out)) {
                    out = devRx.replace(out) { originalWord }
                }
            }
        }

        // 2. Fallback net: convert any Devanagari transliterated/translated character, rank, or monster back!
        for (entry in glossaryEntries) {
            for (hiRx in entry.hindiFallbacks) {
                if (hiRx.containsMatchIn(out)) {
                    out = hiRx.replace(out) { entry.canonical }
                }
            }
        }

        // 3. Soften stiff Shuddh Hindi into natural everyday conversational Hindi ("aam bol chaal")
        for ((formalRx, casual) in conversationalHindiRules) {
            if (formalRx.containsMatchIn(out)) {
                out = formalRx.replace(out, casual)
            }
        }

        // 4. Clean punctuation spacing so Hindi sentences flow naturally
        return out
            .replace(Regex("\\s+([।,?!.:;])"), "$1")
            .replace(Regex("([।?!])([^\\s\"'”’।?!])"), "$1 $2")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
