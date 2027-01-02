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
        val hindiFallbacks: List<Regex> = emptyList(),
        val preserveInMask: Boolean = true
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

        // Characters requested by user (case-sensitive for common-noun homonyms like Darkness / Aqua / Wiz / Chris / Eris!)
        entry("Megumin", listOf("Megumin"), listOf("मेगुमिन", "मेगुमीन", "मेगूमिन")),
        entry("Kazuma", listOf("Kazuma"), listOf("काज़ुमा", "काजुमा", "कज़ुमा", "कजुमा")),
        entry("Darkness", listOf("Darkness"), listOf("डार्कनेस"), caseSensitive = true),
        entry("Chomusuke", listOf("Chomusuke"), listOf("चोमुसुके", "चोमुसके", "चोमुसूके", "चोमसुके")),
        entry("Mitsurugi", listOf("Mitsurugi"), listOf("मित्सुरुगी", "मित्सुरूगी", "मित्सुरगी")),
        entry("YunYun", listOf("Yun[\\s-]?Yun", "Yunyun"), listOf("युन[\\s-]*युन", "युन्यून", "यूनयून")),
        entry("Vanir", listOf("Vanir"), listOf("वानीर", "वनीर", "वानिर")),
        entry("Zesta", listOf("Zesta"), listOf("ज़ेस्टा", "जेस्टा")),
        entry("Chris", listOf("Chris"), listOf("क्रिस"), caseSensitive = true),
        entry("Aqua", listOf("Aqua"), listOf("एक्वा", "अक्वा", "एक्वा़"), caseSensitive = true),
        entry("Eris", listOf("Eris"), listOf("एरिस", "इरीस"), caseSensitive = true),
        entry("Wiz", listOf("Wiz"), listOf("विज़", "विज"), caseSensitive = true),

        // Ranks / Classes / Titles
        entry(
            "Adventurer",
            listOf("Adventurers?"),
            listOf("एडवेंचरर्स", "एडवेंचररों", "एडवेंचरर", "साहसिकों", "साहसी\\s*व्यक्तियों", "साहसी\\s*व्यक्ति", "साहसिक")
        ),
        entry(
            "Crusader",
            listOf("Crusaders?"),
            listOf("क्रूसेडर्स", "क्रुसेडर्स", "क्रूसेडरों", "क्रूसेडर", "क्रुसेडर", "धर्मयोद्धाओं", "धर्मयोद्धा")
        ),
        entry("Lich", listOf("Lich", "Liches"), listOf("लिच")),
        entry("Devil", listOf("Devils?"), listOf("डेविल्स", "डेविल", "शैतानों", "शैतान")),
        entry("Demon", listOf("Demons?"), listOf("डेमन्स", "डीमन्स", "डेमन", "डीमन", "दानवों", "राक्षसों", "दैत्यों", "असुरों", "दानव", "राक्षस")),

        // Monsters requested by user + common fantasy monsters
        entry("slime", listOf("Slimes?"), listOf("स्लाइम्स", "स्लाइमों", "स्लाइम", "स्लाईम", "कीचड़\\s*राक्षसों", "कीचड़\\s*राक्षस")),
        entry("goblin", listOf("Goblins?"), listOf("गोब्लिन्स", "गोब्लिनों", "गॉब्लिन्स", "गोब्लिन", "गॉब्लिन", "गोबलिन")),
        entry("orc", listOf("Orcs?"), listOf("ओर्क्स", "ऑर्क्स", "ओर्कों", "ओर्क", "ऑर्क")),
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

    // Pre-normalization so ML Kit's offline EN->HI neural model translates accurately without
    // dropping negations, mangling curly apostrophes, or stumbling on slang/run-on clauses.
    private val englishPreReplacements: List<Pair<Regex, String>> = listOf(
        // Normalize curly quotes & apostrophes (ML Kit frequently mishandles U+2019 in contractions)
        Regex("[\\u2018\\u2019\\u02BC]") to "'",
        Regex("[\\u201C\\u201D]") to "\"",

        // Fix OCR lowercase 'l' misread for pronoun 'I' in contractions ("l'd" -> "I'd")
        Regex("\\bl'd\\b") to "I'd",
        Regex("\\bl'm\\b") to "I'm",
        Regex("\\bl'll\\b") to "I'll",
        Regex("\\bl've\\b") to "I've",
        // Fix common glued OCR prefixes before character names ("IDarkness" -> "Darkness", "andHey" -> "and... Hey")
        Regex("(?<![A-Za-z])I(Darkness|Aqua|Kazuma|Megumin|Chris|Wiz|Vanir|Eris)(?![A-Za-z])") to "$1",
        Regex("(?<![A-Za-z])(and|but|or)(Hey|Wait|Stop|Oh|No|Yes)(?![A-Za-z])") to "$1... $2",

        // Common light-novel interjections & slang
        Regex("(?<![A-Za-z])[Ss]igh\\.{2,3}(?![A-Za-z])") to "Ah...",
        Regex("(?<![A-Za-z])[Nn]ope(?![A-Za-z])") to "No",
        Regex("(?<![A-Za-z])[Yy]ep(?![A-Za-z])") to "Yes",
        Regex("(?<![A-Za-z])[Yy]eah(?![A-Za-z])") to "Yes",
        Regex("(?<![A-Za-z])wanna(?![A-Za-z])", RegexOption.IGNORE_CASE) to "want to",
        Regex("(?<![A-Za-z])gonna(?![A-Za-z])", RegexOption.IGNORE_CASE) to "going to",
        Regex("(?<![A-Za-z])gotta(?![A-Za-z])", RegexOption.IGNORE_CASE) to "have to",
        Regex("(?<![A-Za-z])kinda(?![A-Za-z])", RegexOption.IGNORE_CASE) to "kind of",
        Regex("(?<![A-Za-z])sorta(?![A-Za-z])", RegexOption.IGNORE_CASE) to "sort of",
        Regex("(?<![A-Za-z])dunno(?![A-Za-z])", RegexOption.IGNORE_CASE) to "do not know",
        Regex("(?<![A-Za-z])ain't(?![A-Za-z])", RegexOption.IGNORE_CASE) to "is not",
        Regex("\\bI'd\\b", RegexOption.IGNORE_CASE) to "I would",
        Regex("\\byou'd\\b", RegexOption.IGNORE_CASE) to "you would",
        Regex("\\bhe'd\\b", RegexOption.IGNORE_CASE) to "he would",
        Regex("\\bshe'd\\b", RegexOption.IGNORE_CASE) to "she would",
        Regex("\\bwe'd\\b", RegexOption.IGNORE_CASE) to "we would",
        Regex("\\bthey'd\\b", RegexOption.IGNORE_CASE) to "they would",

        // Fix "I've got" / "you've got" etc. — ML Kit frequently flips these into NEGATIVE Hindi!
        Regex("\\bI've\\s+got\\b", RegexOption.IGNORE_CASE) to "I have",
        Regex("\\byou've\\s+got\\b", RegexOption.IGNORE_CASE) to "you have",
        Regex("\\bwe've\\s+got\\b", RegexOption.IGNORE_CASE) to "we have",
        Regex("\\bthey've\\s+got\\b", RegexOption.IGNORE_CASE) to "they have",
        Regex("\\bhe's\\s+got\\b", RegexOption.IGNORE_CASE) to "he has",
        Regex("\\bshe's\\s+got\\b", RegexOption.IGNORE_CASE) to "she has",

        // Expand ALL negative contractions explicitly so ML Kit never drops or flips "not"!
        Regex("\\bdon't\\b", RegexOption.IGNORE_CASE) to "do not",
        Regex("\\bdoesn't\\b", RegexOption.IGNORE_CASE) to "does not",
        Regex("\\bdidn't\\b", RegexOption.IGNORE_CASE) to "did not",
        Regex("\\bcan't\\b", RegexOption.IGNORE_CASE) to "cannot",
        Regex("\\bwon't\\b", RegexOption.IGNORE_CASE) to "will not",
        Regex("\\bisn't\\b", RegexOption.IGNORE_CASE) to "is not",
        Regex("\\baren't\\b", RegexOption.IGNORE_CASE) to "are not",
        Regex("\\bwasn't\\b", RegexOption.IGNORE_CASE) to "was not",
        Regex("\\bweren't\\b", RegexOption.IGNORE_CASE) to "were not",
        Regex("\\bhaven't\\b", RegexOption.IGNORE_CASE) to "have not",
        Regex("\\bhasn't\\b", RegexOption.IGNORE_CASE) to "has not",
        Regex("\\bhadn't\\b", RegexOption.IGNORE_CASE) to "had not",
        Regex("\\bcouldn't\\b", RegexOption.IGNORE_CASE) to "could not",
        Regex("\\bwouldn't\\b", RegexOption.IGNORE_CASE) to "would not",
        Regex("\\bshouldn't\\b", RegexOption.IGNORE_CASE) to "should not",
        Regex("\\bmustn't\\b", RegexOption.IGNORE_CASE) to "must not",

        // Expand common positive contractions cleanly
        Regex("\\bI've\\b", RegexOption.IGNORE_CASE) to "I have",
        Regex("\\byou've\\b", RegexOption.IGNORE_CASE) to "you have",
        Regex("\\bwe've\\b", RegexOption.IGNORE_CASE) to "we have",
        Regex("\\bthey've\\b", RegexOption.IGNORE_CASE) to "they have",
        Regex("\\bI'm\\b", RegexOption.IGNORE_CASE) to "I am",
        Regex("\\byou're\\b", RegexOption.IGNORE_CASE) to "you are",
        Regex("\\bwe're\\b", RegexOption.IGNORE_CASE) to "we are",
        Regex("\\bthey're\\b", RegexOption.IGNORE_CASE) to "they are",
        Regex("\\bI'll\\b", RegexOption.IGNORE_CASE) to "I will",
        Regex("\\byou'll\\b", RegexOption.IGNORE_CASE) to "you will",
        Regex("\\bwe'll\\b", RegexOption.IGNORE_CASE) to "we will",
        Regex("\\bthey'll\\b", RegexOption.IGNORE_CASE) to "they will",
        Regex("\\bhe'll\\b", RegexOption.IGNORE_CASE) to "he will",
        Regex("\\bshe'll\\b", RegexOption.IGNORE_CASE) to "she will",

        // Insert missing "that" in "so much/many X I/you/he/she/we/they ..." clauses so ML Kit
        // keeps cause-and-effect accurate (fixes "so much money I do not even need to work!")
        Regex("\\b(so\\s+(?:much|many)\\s+[A-Za-z]+)\\s+(I|you|he|she|we|they)\\b", RegexOption.IGNORE_CASE) to "$1 that $2",

        // Fix common slang, light-novel terms, and idioms so ML Kit translates the REAL meaning
        Regex("\\bshopkeep\\b", RegexOption.IGNORE_CASE) to "shopkeeper",
        Regex("\\bdeadbeat\\b", RegexOption.IGNORE_CASE) to "useless",
        Regex("\\bplacate\\b", RegexOption.IGNORE_CASE) to "calm down",
        Regex("\\bvalued\\s+regular\\b", RegexOption.IGNORE_CASE) to "special regular customer",
        Regex("\\bGuess\\s+what\\?", RegexOption.IGNORE_CASE) to "Do you know what happened?",
        Regex("\\bconsumable\\s+item\\b", RegexOption.IGNORE_CASE) to "item that gets used up",
        Regex("\\bzero\\s+demand\\b", RegexOption.IGNORE_CASE) to "no demand",
        Regex("\\bbeginning\\s+adventurers\\b", RegexOption.IGNORE_CASE) to "new adventurers",
        Regex("\\babsorbing\\s+([A-Za-z']+\\s+story)\\b", RegexOption.IGNORE_CASE) to "listening to $1",
        Regex("\\b(my|your|his|her|our|their|[A-Z][a-z]+'s)\\s+old\\s+man\\b") to "$1 father",
        Regex("\\bnot\\s+that\\s+I\\s+think\\s+you\\s+necessarily\\s+", RegexOption.IGNORE_CASE) to "it is not like I think you ",
        Regex("\\bfar\\s+be\\s+it\\s+from\\s+me\\s+to\\b", RegexOption.IGNORE_CASE) to "I would never",
        Regex("\\bbestower\\s+of\\s+that\\s+curse\\b", RegexOption.IGNORE_CASE) to "one who gave that curse",
        Regex("\\bbestower\\s+of\\b", RegexOption.IGNORE_CASE) to "one who gave",
        Regex("\\bnot\\s+quite\\s+right\\s+in\\s+the\\s+head\\b", RegexOption.IGNORE_CASE) to "a little crazy",
        Regex("\\bright\\s+in\\s+the\\s+head\\b", RegexOption.IGNORE_CASE) to "sane",
        Regex("\\ball\\s+sorts\\s+of\\b", RegexOption.IGNORE_CASE) to "all kinds of",
        Regex("\\bpretty\\s+much\\s+sounds\\s+like\\s+you\\b", RegexOption.IGNORE_CASE) to "sounds just like you",
        Regex("\\bsounds\\s+just\\s+like\\s+you\\b", RegexOption.IGNORE_CASE) to "sounds just like you",
        Regex("\\bplug\\s+your\\s+ears\\b", RegexOption.IGNORE_CASE) to "cover your ears",
        Regex("\\bplugged\\s+my\\s+ears\\b", RegexOption.IGNORE_CASE) to "covered my ears",
        Regex("\\bplugging\\s+my\\s+ears\\b", RegexOption.IGNORE_CASE) to "covering my ears",
        Regex("\\bquick\\s+on\\s+the\\s+uptake\\b", RegexOption.IGNORE_CASE) to "quick to understand",
        Regex("\\bfor\\s+goodness'?\\s+sake\\b", RegexOption.IGNORE_CASE) to "oh my god",
        Regex("\\btalk\\s+about\\s+a\\s+waste\\b", RegexOption.IGNORE_CASE) to "what a waste",
        Regex("\\bwith\\s+a\\s+big\\s+grin\\b", RegexOption.IGNORE_CASE) to "with a big smile",
        Regex("\\bheaded\\s+off\\b", RegexOption.IGNORE_CASE) to "left",
        Regex("\\bhead\\s+off\\b", RegexOption.IGNORE_CASE) to "leave",
        Regex("\\bfor\\s+once\\b", RegexOption.IGNORE_CASE) to "this time",
        Regex("\\bcalm\\s+down\\b", RegexOption.IGNORE_CASE) to "relax",
        Regex("\\bNow,\\s*now,\\s*", RegexOption.IGNORE_CASE) to "Hey, hey, ",
        Regex("(^|[\"“‘'\\n.!?]\\s*)Well,\\s*", RegexOption.IGNORE_CASE) to "$1Actually, ",
        Regex("\\b(amount|money|cash|gold|coins)\\b([^.?!]{0,35})\\bcould\\s+be\\s+used\\b", RegexOption.IGNORE_CASE) to "$1$2could be spent",
        Regex("\\blooked\\s+up\\s+from\\s+(her|his|my|their)\\s+hands\\b", RegexOption.IGNORE_CASE) to "raised $1 eyes from $1 hands",
        Regex("\\bfeel\\s+bad\\s+for\\b", RegexOption.IGNORE_CASE) to "feel sorry for",
        Regex("\\b(So|Oh|Well),\\s+uh,\\s*", RegexOption.IGNORE_CASE) to "$1, ",
        Regex("\\b\\s+uh,\\s*", RegexOption.IGNORE_CASE) to " ",
        Regex("\\bBwa-ha-ha!?", RegexOption.IGNORE_CASE) to "Ha-ha-ha!",

        // Disambiguate noun "safe" (money box / vault -> तिजोरी) vs adjective "safe" (सुरक्षित)!
        Regex(
            "\\b(in|into|inside|from|open|opened|close|closed|lock|locked|unlock|unlocked|crack|cracked|rob|robbed)\\s+(the|that|this|a|my|your|his|her|our|their)\\s+safe\\b",
            RegexOption.IGNORE_CASE
        ) to "$1 $2 vault",
        Regex(
            "\\b(the|that|this|my|your|his|her|our|their)\\s+(locked|iron|metal|secret|hidden|bank|office)\\s+safe\\b",
            RegexOption.IGNORE_CASE
        ) to "$1 $2 vault",
        Regex(
            "\\b(the|that|this|my|your|his|her|our|their)\\s+safe(?=(?:[?.!,;:\"”)]|\\s+(?:is|was|had|has|were|door|lock|money|cash|gold|coins|contents|inside)\\b|$))",
            RegexOption.IGNORE_CASE
        ) to "$1 vault",

        // Light formal -> everyday English pre-smoothing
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
    // Sorted longest-first so multi-word phrases replace before single words.
    private val conversationalHindiRules: List<Pair<Regex, String>> = listOf(
        // Contextual disambiguation: container noun "safe" -> "तिजोरी" (never adjective "सुरक्षित"!)
        "उस सुरक्षित में" to "उस तिजोरी में",
        "इस सुरक्षित में" to "इस तिजोरी में",
        "सुरक्षित में रखे" to "तिजोरी में रखे",
        "सुरक्षित में रखा" to "तिजोरी में रखा",
        "सुरक्षित में रखी" to "तिजोरी में रखी",
        "सुरक्षित के अंदर" to "तिजोरी के अंदर",
        "सुरक्षित के भीतर" to "तिजोरी के अंदर",
        "सुरक्षित में" to "तिजोरी में",
        "सुरक्षित से" to "तिजोरी से",
        "सुरक्षित को खोला" to "तिजोरी खोली",
        "सुरक्षित खोला" to "तिजोरी खोली",
        "सुरक्षित खोल" to "तिजोरी खोल",
        "सुरक्षित बंद" to "तिजोरी बंद",
        "उस सुरक्षित" to "उस तिजोरी",
        "इस सुरक्षित" to "इस तिजोरी",
        "वॉल्ट" to "तिजोरी",
        "तिजौरी" to "तिजोरी",

        // Natural Hindi fixes for common literal ML Kit translations
        "आंख की झपकी में" to "पलक झपकते ही",
        "आँख की झपकी में" to "पलक झपकते ही",
        "तकनीकी रूप से" to "तकनीकी तौर पर",
        "कान प्लग न करें" to "कान बंद मत करो",
        "कान प्लग" to "कान बंद",
        "दिमाग में बिल्कुल सही नहीं" to "दिमाग से थोड़ा सनकी",
        "दिमाग में सही नहीं" to "दिमाग से ठीक नहीं",
        "मूल्यवान नियमित" to "खास नियमित ग्राहक",
        "उपभोग्य चीज़" to "इस्तेमाल होकर खत्म होने वाली चीज़",
        "शून्य मांग" to "कोई मांग नहीं",
        "इंतज़ार करें।" to "रुको।",
        "प्रतीक्षा करें।" to "रुको।",
        "अभिशाप" to "श्राप",
        "अवशोषित कर रहा था" to "सुन रहा था",
        "अवशोषित कर रही थी" to "सुन रही थी",
        "शापकोप" to "दुकानदार",
        "शॉपकीप" to "दुकानदार",
        "डेडबीट" to "निकम्मा",
        "अच्छी तरह से," to "खैर,",
        "हा-हा-हा!" to "ब्वा-हा-हा!",
        "अधिक समय तक" to "ज़्यादा देर",
        "उसे शांत करने की कोशिश करना बंद कर दिया" to "उसे शांत करने की कोशिश छोड़ दी",
        "को शांत करने की कोशिश करना बंद कर दिया" to "को शांत करने की कोशिश छोड़ दी",
        "राशि नहीं थी" to "रकम नहीं थी",
        "मात्रा को बहाल कर सकता है" to "ताक़त को वापस ला सकता है",
        "बहाल कर सकता है" to "वापस ला सकता है",
        "पुराने आदमी" to "पिता",
        "मूल्य पर" to "कीमत पर",
        "इच्छुक थे" to "तैयार थे",
        "यह तुम्हारी तरह बहुत ज्यादा लगता है" to "यह बिल्कुल तुम पर फिट बैठता है",
        "तुम्हारी तरह बहुत ज्यादा लगता है" to "बिल्कुल तुम जैसा ही लगता है",

        "आवश्यकता नहीं है" to "ज़रूरत नहीं है",
        "आवश्यकता नहीं" to "ज़रूरत नहीं",
        "आवश्यकताएँ" to "ज़रूरतें",
        "आवश्यकताओं" to "ज़रूरतों",
        "आवश्यकता" to "ज़रूरत",
        "आवश्यक" to "ज़रूरी",
        "सहायता कीजिए" to "मदद करो",
        "सहायता करें" to "मदद करें",
        "सहायता" to "मदद",
        "प्रतीत होता है" to "लगता है",
        "प्रतीत हुई" to "लगी",
        "प्रतीत हुआ" to "लगा",
        "प्रतीति" to "अहसास",
        "क्षमा कीजिए" to "माफ़ करना",
        "क्षमा करें" to "माफ़ करना",
        "क्षमा" to "माफ़ी",
        "निश्चित रूप से" to "पक्का",
        "कदापि नहीं" to "बिल्कुल नहीं",
        "दुर्भाग्यवश" to "बदकिस्मती से",
        "सौभाग्यवश" to "अच्छी बात है कि",
        "एक बार के लिए" to "पहली बार",
        "रुचि रखती है" to "दिलचस्पी रखती है",
        "रुचि रखता है" to "दिलचस्पी रखता है",
        "रुचि" to "दिलचस्पी",
        "विनती करता हूँ" to "गुज़ारिश करता हूँ",
        "विनती करता हूं" to "गुज़ारिश करता हूं",
        "विनती" to "गुज़ारिश",
        "निर्दयतापूर्वक" to "बेदर्दी से",
        "सावधानीपूर्वक" to "संभलकर",
        "शीघ्रतापूर्वक" to "फटाफट",
        "शीघ्र ही" to "जल्दी ही",
        "शीघ्र" to "जल्दी",
        "तत्पश्चात्" to "उसके बाद",
        "तत्पश्चात" to "उसके बाद",
        "उत्तर दिया" to "जवाब दिया",
        "उत्तर" to "जवाब",
        "प्रश्न पूछा" to "सवाल पूछा",
        "प्रश्न" to "सवाल",
        "सकारात्मक" to "अच्छी",
        "नकारात्मक" to "बुरी",
        "पर्याप्त" to "काफ़ी",
        "अत्यधिक" to "बहुत ज़्यादा",
        "अत्यंत" to "बहुत",
        "अंततः" to "आख़िरकार",
        "तत्काल" to "तुरंत",
        "परंतु" to "लेकिन",
        "परन्तु" to "लेकिन",
        "किंतु" to "लेकिन",
        "किन्तु" to "लेकिन",
        "यद्यपि" to "हालाँकि",
        "तथापि" to "फिर भी",
        "अतः" to "इसलिए",
        "यदि" to "अगर",
        "अथवा" to "या",
        "तथा" to "और",
        "एवं" to "और",
        "केवल" to "सिर्फ़",
        "कदाचित" to "शायद",
        "संभवतः" to "शायद",
        "असंभव" to "नामुमकिन",
        "संभव" to "मुमकिन",
        "अर्थात्" to "मतलब",
        "अर्थात" to "मतलब",
        "प्रारम्भ" to "शुरू",
        "प्रारंभ" to "शुरू",
        "समाप्त" to "खत्म",
        "प्रतीक्षा" to "इंतज़ार",
        "उपस्थित" to "मौजूद",
        "उपलब्ध" to "मौजूद",
        "प्रसन्नता" to "खुशी",
        "प्रसन्न" to "खुश",
        "क्रोधित" to "गुस्से में",
        "क्रोध" to "गुस्सा",
        "अद्भुत" to "कमाल",
        "विशालकाय" to "बहुत बड़ा",
        "विशाल" to "बहुत बड़ा",
        "सम्पूर्ण" to "पूरा",
        "संपूर्ण" to "पूरा",
        "अवश्य" to "ज़रूर",
        "यथार्थ" to "सच",
        "स्वयं" to "खुद",
        "समस्या" to "दिक्कत",
        "आश्चर्यचकित" to "हैरान",
        "आश्चर्य" to "हैरानी",
        "विचित्र" to "अजीब",
        "भयानक" to "डरावना",
        "भयभीत" to "डरा हुआ",
        "भय" to "डर",
        "मित्रों" to "दोस्तों",
        "मित्र" to "दोस्त",
        "शत्रुओं" to "दुश्मनों",
        "शत्रु" to "दुश्मन",
        "धन्यवाद" to "शुक्रिया",
        "कृपया" to "प्लीज़",
        "प्रयत्न" to "कोशिश",
        "प्रयास" to "कोशिश",
        "चेष्टा" to "कोशिश",
        "असमर्थ" to "नहीं कर पाने वाला",
        "दृष्टि" to "नज़र",
        "निर्णय" to "फ़ैसला",
        "सत्य" to "सच",
        "असत्य" to "झूठ",
        "रात्रि" to "रात",
        "दिवस" to "दिन",
        "प्राप्त" to "मिला",
        "भोजन" to "खाना",
        "जल" to "पानी",
        "व्यक्ति" to "इंसान",
        "बालक" to "लड़का",
        "बालिका" to "लड़की",
        "युद्ध" to "लड़ाई",
        "कक्ष" to "कमरा",
        "गृह" to "घर",
        "द्वार" to "दरवाज़ा",
        "मार्ग" to "रास्ता",
        "स्मित" to "मुस्कान",
        "विश्राम" to "आराम",
        "चिकित्सा" to "इलाज",
        "निवास" to "रहना",
        "पुत्र" to "बेटा",
        "पुत्री" to "बेटी",
        "सदैव" to "हमेशा",
        "अवसर" to "मौक़ा",
        "कारण" to "वजह",
        "परिस्थिति" to "हालत",
        "स्थिति" to "हालत",
        "अनुभव" to "तजुर्बा",
        "प्रभाव" to "असर",
        "संकट" to "मुसीबत",
        "कष्ट" to "दिक्कत",
        "वस्तुएँ" to "चीज़ें",
        "वस्तु" to "चीज़",
        "स्थान" to "जगह",
        "प्रत्येक" to "हर",
        "उपयोग" to "इस्तेमाल",
        "प्रयोग" to "इस्तेमाल",
        "दोष" to "गलती",
        "दंड" to "सज़ा",
        "सम्मान" to "इज़्ज़त",
        "अपमान" to "बेइज़्ज़ती",
        "संदेह" to "शक",
        "विश्वास" to "भरोसा",
        "साहस" to "हिम्मत",
        "बुद्धिमान" to "समझदार",
        "मूर्ख" to "बेवक़ूफ़",
        "कठिन" to "मुश्किल",
        "सरल" to "आसान",
        "अंतिम" to "आख़िरी",
        "प्रथम" to "पहला",
        "वार्तालाप" to "बातचीत",
        "समाचार" to "खबर",
        "प्रकार" to "तरह",
        "निद्रा" to "नींद",
        "स्वप्न" to "सपना",
        "स्मरण" to "याद",
        "प्रशंसा" to "तारीफ़",
        "विवाह" to "शादी",
        "आदेश" to "हुक्म",
        "आक्रमण" to "हमला",
        "पराजय" to "हार",
        "विजय" to "जीत",
        "पीड़ा" to "दर्द",
        "व्याकुल" to "बेचैन",
        "मौन" to "चुप",
        "अग्नि" to "आग",
        "सूर्य" to "सूरज",
        "चंद्रमा" to "चाँद",
        "हृदय" to "दिल",
        "वस्त्र" to "कपड़े",
        "निर्धन" to "गरीब",
        "धनी" to "अमीर",
        "अपशिष्ट" to "बेकार",
        "व्यर्थ" to "बेकार",
        "अनेक" to "कई",
        "प्रकट" to "सामने",
        "टिप्पणी" to "बात",
        "इत्यादि" to "वग़ैरह",
        "स्वीकार" to "मान",
        "अस्वीकार" to "मना",
        "निर्माण" to "बनाना",
        "नष्ट" to "खत्म"
    )
        .sortedByDescending { it.first.length }
        .map { (formal, casual) -> hindiRule(formal, casual) }

    private fun entry(
        canonical: String,
        englishForms: List<String>,
        hindiForms: List<String> = emptyList(),
        caseSensitive: Boolean = false
    ): GlossaryEntry {
        val pattern = englishForms.joinToString("|") { "(?<![A-Za-z])$it(?![A-Za-z])" }
        val hiRegexes = hindiForms.map { hf ->
            // Safe boundary around Devanagari words (not glued to another Devanagari letter/matra)
            Regex("(?<![\\u0900-\\u097F])$hf(?![\\u0900-\\u097F])")
        }
        return GlossaryEntry(
            canonical = canonical,
            englishPattern = if (caseSensitive) Regex(pattern) else Regex(pattern, RegexOption.IGNORE_CASE),
            hindiFallbacks = hiRegexes,
            preserveInMask = true
        )
    }

    private fun hindiRule(formal: String, casual: String): Pair<Regex, String> {
        return Regex("(?<![\\u0900-\\u097F])${Pattern.quote(formal)}(?![\\u0900-\\u097F])") to casual
    }

    /**
     * Pre-normalizes English idioms/contractions and shields ALL protected character names,
     * ranks, and monster terms with clean alphabetic proper-name sentinel tokens (so ML Kit
     * NEVER translates "Darkness" to "अंधेरा/अंधेरे" or "toad" to "मेंढक" while keeping grammar natural).
     */
    fun maskProtectedTerms(englishInput: String): Pair<String, Map<String, String>> {
        var working = englishInput
        englishPreReplacements.forEach { (rx, replacement) ->
            working = rx.replace(working, replacement)
        }

        val tokenMap = linkedMapOf<String, String>()
        var idx = 0

        for (entry in glossaryEntries) {
            if (!entry.preserveInMask) continue

            working = entry.englishPattern.replace(working) { match ->
                val rawMatched = match.value
                val keepText = when {
                    entry.canonical.equals("YunYun", ignoreCase = true) -> "YunYun"
                    entry.canonical.equals("ArcPriest", ignoreCase = true) -> "ArcPriest"
                    entry.canonical.equals("Arc-Wizard", ignoreCase = true) -> "Arc-Wizard"
                    entry.canonical.equals("Emperor Zel", ignoreCase = true) -> "Emperor Zel"
                    entry.canonical.equals("Devil King", ignoreCase = true) -> "Devil King"
                    entry.canonical.first().isUpperCase() -> entry.canonical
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

        // 4. Clean punctuation spacing & accidental duplicate spaces from pre-replacements
        return out
            .replace(Regex("\\s+([।,?!.:;])"), "$1")
            .replace(Regex("([।?!])([^\\s\"'”’।?!])"), "$1 $2")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Lightweight glossary-only rollback for Cloud AI output: keeps Gemini's natural phrasing
     * completely untouched while forcing any transliterated protected name/rank/monster back
     * to its original English spelling.
     */
    fun restoreProtectedNamesOnly(cloudHindi: String): String {
        var out = cloudHindi
        for (entry in glossaryEntries) {
            for (hiRx in entry.hindiFallbacks) {
                if (hiRx.containsMatchIn(out)) {
                    out = hiRx.replace(out) { entry.canonical }
                }
            }
        }
        return out
    }
}
