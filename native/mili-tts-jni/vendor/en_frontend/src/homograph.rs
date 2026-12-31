//! Contextual English homograph disambiguator and `NeuralYomiEn` hook for M1.

use serde::{Deserialize, Serialize};

use crate::symbols::{parse_arpa_seq, Phone};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ResolutionSource {
    LexiconPrimary,
    ContextRule,
    FixedSpan,
    OovMorph,
    OovRule,
    NeuralYomi,
}

/// Optional neural homograph / polyphone disambiguator hook (`mili-yomi-en` GGUF in M1).
pub trait NeuralYomiEn {
    /// Given the sequence of normalized lowercase word tokens in a clause/utterance,
    /// return optional ARPAbet `Phone` overrides aligned 1:1 with `words`.
    fn disambiguate(&self, words: &[&str]) -> Vec<Option<Vec<Phone>>>;
}

/// Context around a target word token in the normalized word stream.
pub struct WordContext<'a> {
    pub surface: &'a str,
    pub lower: &'a str,
    pub idx: usize,
    pub words_lower: &'a [&'a str],
    pub prev_is_punct: bool,
    pub next_is_punct: bool,
}

impl<'a> WordContext<'a> {
    fn prev(&self) -> Option<&'a str> {
        if self.prev_is_punct || self.idx == 0 {
            None
        } else {
            self.words_lower.get(self.idx - 1).copied()
        }
    }

    fn prev2(&self) -> Option<&'a str> {
        if self.prev_is_punct || self.idx < 2 {
            None
        } else {
            self.words_lower.get(self.idx - 2).copied()
        }
    }

    fn prev3(&self) -> Option<&'a str> {
        if self.prev_is_punct || self.idx < 3 {
            None
        } else {
            self.words_lower.get(self.idx - 3).copied()
        }
    }

    fn next(&self) -> Option<&'a str> {
        if self.next_is_punct {
            None
        } else {
            self.words_lower.get(self.idx + 1).copied()
        }
    }

    fn window_contains(&self, before: usize, after: usize, targets: &[&str]) -> bool {
        let lo = self.idx.saturating_sub(before);
        let hi = (self.idx + after + 1).min(self.words_lower.len());
        for i in lo..hi {
            if i == self.idx {
                continue;
            }
            if targets.contains(&self.words_lower[i]) {
                return true;
            }
        }
        false
    }
}

const VERB_PRE_AUX: &[&str] = &[
    "to", "will", "shall", "can", "could", "would", "should", "may", "might", "must", "do",
    "does", "did", "don't", "doesn't", "didn't", "won't", "can't", "cannot", "couldn't",
    "wouldn't", "shouldn't", "please", "let's", "not", "never", "always", "often", "sometimes",
    "usually", "rarely", "seldom", "really", "strongly", "firmly", "politely", "flatly",
    "actively", "easily", "quickly", "slowly", "officially", "publicly", "simply", "just",
    "also", "still", "help", "helps", "helped", "let", "lets", "make", "makes", "made",
];

const SUBJECT_PRONOUNS_NON3SG: &[&str] = &["i", "you", "we", "they", "who"];

const NOUN_PRE_DET_PREP: &[&str] = &[
    "a", "an", "the", "this", "that", "these", "those", "my", "your", "his", "her", "its", "our",
    "their", "one", "two", "three", "four", "five", "some", "any", "no", "every", "each",
    "another", "other", "such", "many", "few", "several", "most", "more", "less", "much",
    "little", "new", "old", "big", "small", "great", "good", "bad", "best", "worst", "first",
    "second", "third", "last", "next", "final", "initial", "current", "past", "future", "special",
    "birthday", "christmas", "wedding", "world", "official", "public", "private", "medical",
    "criminal", "driving", "parking", "building", "work", "signed", "legal", "written", "fresh",
    "local", "organic", "toxic", "household", "solid", "dry", "vast", "hot", "quiet", "entire",
    "whole", "major", "minor", "main", "key", "open", "secret", "strange", "heavy", "sharp",
    "flying", "bright", "dark", "direct", "rapid", "steady", "huge", "significant", "personal",
    "scientific", "research", "software", "side", "armed", "violent", "bitter", "social",
    "economic", "annual", "monthly", "daily", "weekly", "net", "gross", "total", "sharp",
    "sudden", "slight", "massive", "prime", "main", "primary", "chief", "at", "in", "on", "of",
    "for", "with", "from", "into", "across", "through", "about", "without", "under", "over", "as",
    "by", "during", "between", "against", "toward", "towards", "near", "around",
];

fn is_verb_context(ctx: &WordContext<'_>) -> bool {
    if let Some(p) = ctx.prev() {
        if VERB_PRE_AUX.contains(&p) || SUBJECT_PRONOUNS_NON3SG.contains(&p) {
            return true;
        }
        // Contractions ending in 'll / 'd / 've
        if p.ends_with("'ll") || p.ends_with("'d") || p.ends_with("'ve") {
            return true;
        }
        // Plural subject noun (not a determiner/preposition/possessive) followed by a verb complement
        // e.g. "Metals contract in the cold", "Prices increase rapidly", "Teams present the results".
        if p.len() >= 4
            && p.ends_with('s')
            && !p.ends_with("'s")
            && !p.ends_with("ss")
            && !NOUN_PRE_DET_PREP.contains(&p)
        {
            if let Some(n) = ctx.next() {
                if matches!(
                    n,
                    "in" | "into"
                        | "on"
                        | "to"
                        | "with"
                        | "from"
                        | "the"
                        | "a"
                        | "an"
                        | "it"
                        | "them"
                        | "us"
                        | "when"
                        | "under"
                        | "rapidly"
                        | "quickly"
                        | "slowly"
                        | "easily"
                ) {
                    return true;
                }
            }
        }
    }
    false
}

fn is_noun_context(ctx: &WordContext<'_>) -> bool {
    if let Some(p) = ctx.prev() {
        if NOUN_PRE_DET_PREP.contains(&p) || p.ends_with("'s") {
            return true;
        }
    }
    false
}

/// Disambiguate a noun/verb stress-shift homograph using general POS/syntactic cues.
fn disambiguate_noun_verb(
    ctx: &WordContext<'_>,
    noun_arpa: &str,
    verb_arpa: &str,
    default_verb: bool,
) -> Option<Vec<Phone>> {
    // Explicit noun cues win when immediately preceded by article/determiner/possessive/preposition
    // (note: `"to"` is in VERB_PRE_AUX, not NOUN_PRE_DET_PREP).
    if is_noun_context(ctx) {
        return parse_arpa_seq(noun_arpa);
    }
    if is_verb_context(ctx) {
        return parse_arpa_seq(verb_arpa);
    }
    if default_verb {
        parse_arpa_seq(verb_arpa)
    } else {
        parse_arpa_seq(noun_arpa)
    }
}

/// Attempt to disambiguate known English homographs from local syntactic/lexical context.
/// Returns `Some(phones)` only when a homograph rule applies.
pub fn disambiguate_homograph(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    match ctx.lower {
        "read" => disambiguate_read(ctx),
        "lead" => disambiguate_lead(ctx),
        "live" => disambiguate_live(ctx),
        "present" => disambiguate_present(ctx),
        "record" => disambiguate_noun_verb(ctx, "R EH1 K ER0 D", "R IH0 K AO1 R D", false),
        "project" => disambiguate_noun_verb(ctx, "P R AA1 JH EH0 K T", "P R AH0 JH EH1 K T", false),
        "object" => disambiguate_object(ctx),
        "permit" => disambiguate_noun_verb(ctx, "P ER1 M IH0 T", "P ER0 M IH1 T", false),
        "contract" => disambiguate_noun_verb(ctx, "K AA1 N T R AE2 K T", "K AH0 N T R AE1 K T", false),
        "refuse" => disambiguate_refuse(ctx),
        "desert" => disambiguate_desert(ctx),
        "produce" => disambiguate_noun_verb(ctx, "P R OW1 D UW0 S", "P R AH0 D UW1 S", true),
        "conflict" => disambiguate_noun_verb(ctx, "K AA1 N F L IH0 K T", "K AH0 N F L IH1 K T", false),
        "contrast" => disambiguate_noun_verb(ctx, "K AA1 N T R AE0 S T", "K AH0 N T R AE1 S T", false),
        "progress" => disambiguate_noun_verb(ctx, "P R AA1 G R EH0 S", "P R AH0 G R EH1 S", false),
        "suspect" => disambiguate_noun_verb(ctx, "S AH1 S P EH0 K T", "S AH0 S P EH1 K T", false),
        "export" => disambiguate_noun_verb(ctx, "EH1 K S P AO0 R T", "IH0 K S P AO1 R T", false),
        "import" => disambiguate_noun_verb(ctx, "IH1 M P AO0 R T", "IH0 M P AO1 R T", false),
        "increase" => disambiguate_noun_verb(ctx, "IH1 N K R IY0 S", "IH0 N K R IY1 S", true),
        "decrease" => disambiguate_noun_verb(ctx, "D IY1 K R IY0 S", "D IH0 K R IY1 S", true),
        "insult" => disambiguate_noun_verb(ctx, "IH1 N S AH0 L T", "IH0 N S AH1 L T", false),
        "rebel" => disambiguate_noun_verb(ctx, "R EH1 B AH0 L", "R IH0 B EH1 L", false),
        "conduct" => disambiguate_noun_verb(ctx, "K AA1 N D AH0 K T", "K AH0 N D AH1 K T", false),
        "close" => disambiguate_close(ctx),
        "wind" => disambiguate_wind(ctx),
        "tear" => disambiguate_tear(ctx),
        "minute" => disambiguate_minute(ctx),
        "use" => disambiguate_use(ctx),
        "house" => disambiguate_house(ctx),
        "polish" => disambiguate_polish(ctx),
        "bow" => disambiguate_bow(ctx),
        "bass" => disambiguate_bass(ctx),
        "row" => disambiguate_row(ctx),
        "wound" => disambiguate_wound(ctx),
        _ => None,
    }
}

fn disambiguate_read(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const PRESENT: &str = "R IY1 D";
    const PAST: &str = "R EH1 D";

    // Explicit infinitive/modal/imperative cues -> /R IY1 D/
    if let Some(p) = ctx.prev() {
        if matches!(
            p,
            "to" | "will"
                | "shall"
                | "can"
                | "could"
                | "would"
                | "should"
                | "may"
                | "might"
                | "must"
                | "do"
                | "does"
                | "did"
                | "don't"
                | "doesn't"
                | "didn't"
                | "won't"
                | "can't"
                | "cannot"
                | "couldn't"
                | "wouldn't"
                | "shouldn't"
                | "please"
                | "let's"
                | "a"
                | "good"
                | "great"
                | "quick"
                | "easy"
                | "worth"
                | "hard"
                | "fun"
                | "better"
                | "best"
        ) || p.ends_with("'ll")
            || p.ends_with("'d")
        {
            return parse_arpa_seq(PRESENT);
        }
    }

    // Perfect / passive auxiliaries and past adverbs -> /R EH1 D/
    if let Some(p) = ctx.prev() {
        if matches!(
            p,
            "has"
                | "have"
                | "had"
                | "was"
                | "were"
                | "been"
                | "being"
                | "already"
                | "just"
                | "never"
                | "ever"
                | "recently"
                | "previously"
                | "once"
                | "yesterday"
                | "widely"
                | "well"
                | "carefully"
                | "he"
                | "she"
                | "it"
        ) || p.ends_with("'ve")
            || p.ends_with("'s")
        {
            return parse_arpa_seq(PAST);
        }
    }
    if let Some(p2) = ctx.prev2() {
        if matches!(p2, "has" | "have" | "had" | "was" | "were" | "been")
            || p2.ends_with("'ve")
        {
            return parse_arpa_seq(PAST);
        }
    }

    // Clause-initial imperative ("Read the instructions.") -> /R IY1 D/
    if ctx.prev().is_none() {
        return parse_arpa_seq(PRESENT);
    }

    // Past-time cues in local window ("I read that book yesterday", "I read it last week")
    if ctx.window_contains(
        3,
        6,
        &[
            "yesterday",
            "ago",
            "last",
            "earlier",
            "already",
            "previously",
            "before",
        ],
    ) {
        return parse_arpa_seq(PAST);
    }

    // Present/habitual cues ("I read every day", "they read books")
    if let Some(p) = ctx.prev() {
        if SUBJECT_PRONOUNS_NON3SG.contains(&p) {
            return parse_arpa_seq(PRESENT);
        }
    }

    // Default to present /R IY1 D/ unless strong past cues exist
    parse_arpa_seq(PRESENT)
}

fn disambiguate_lead(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const VERB_FRONT: &str = "L IY1 D";
    const METAL: &str = "L EH1 D";

    const METAL_NEXT: &[&str] = &[
        "pipe", "pipes", "paint", "poisoning", "acid", "battery", "batteries", "weight", "weights",
        "bullet", "bullets", "shot", "sheet", "sheets", "solder", "pencil", "pencils", "lined",
        "free", "based", "glass", "crystal", "balloon", "balloons", "oxide", "ore", "mine",
        "mines", "mining", "sinker", "apron", "vest", "shield", "shielding", "contamination",
        "levels", "dust", "fumes", "alloy", "metal", "bars", "bar", "ingot", "ingots", "core",
    ];
    const METAL_PREV: &[&str] = &[
        "heavy", "solid", "pure", "molten", "liquid", "toxic", "poisonous", "pencil", "metallic",
        "contains", "containing", "zero", "of", "like", "than",
    ];

    if let Some(n) = ctx.next() {
        if METAL_NEXT.contains(&n) {
            return parse_arpa_seq(METAL);
        }
    }
    if let Some(p) = ctx.prev() {
        if METAL_PREV.contains(&p) {
            // Guard: "instead of lead" vs "ahead of lead" - "heavy as lead", "made of lead" -> metal
            return parse_arpa_seq(METAL);
        }
    }
    if ctx.window_contains(
        4,
        4,
        &[
            "copper", "iron", "zinc", "mercury", "tin", "gold", "silver", "metal", "metals",
            "toxic", "poisoning", "pipes", "paint", "heavy",
        ],
    ) && !is_verb_context(ctx)
    {
        return parse_arpa_seq(METAL);
    }

    parse_arpa_seq(VERB_FRONT)
}

fn is_adverbial_live_next(next: Option<&str>) -> bool {
    match next {
        None => true,
        Some(n) => matches!(
            n,
            "in" | "on"
                | "at"
                | "from"
                | "to"
                | "via"
                | "over"
                | "through"
                | "with"
                | "without"
                | "by"
                | "for"
                | "as"
                | "during"
                | "now"
                | "today"
                | "tonight"
                | "tomorrow"
                | "online"
                | "right"
                | "every"
                | "and"
                | "or"
                | "but"
                | "so"
                | "while"
                | "when"
                | "where"
                | "if"
                | "because"
                | "before"
                | "after"
                | "until"
        ),
    }
}

fn disambiguate_live(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const VERB: &str = "L IH1 V";
    const ADJ: &str = "L AY1 V";

    const DIRECT_ADVERBIAL_VERBS: &[&str] = &[
        "go", "goes", "went", "going", "gone", "is", "are", "was", "were", "be", "been", "being",
        "stay", "stays", "broadcast", "broadcasts", "broadcasting", "broadcasted", "stream",
        "streams", "streaming", "streamed", "livestream", "livestreams", "livestreaming",
        "livestreamed", "perform", "performs", "performing", "performed", "play", "plays",
        "playing", "played", "watch", "watches", "watching", "watched", "record", "records",
        "recording", "recorded", "capture", "captures", "capturing", "captured", "air", "airs",
        "airing", "aired", "transmit", "transmits", "transmitting", "transmitted", "film", "films",
        "filming", "filmed", "seen", "heard",
    ];

    const OBJECT_COMPLEMENT_VERBS: &[&str] = &[
        "hear", "hears", "hearing", "heard", "see", "sees", "seeing", "saw", "seen", "watch",
        "watches", "watching", "watched", "catch", "catches", "catching", "caught", "broadcast",
        "broadcasts", "broadcasting", "broadcasted", "stream", "streams", "streaming", "streamed",
        "livestream", "livestreams", "livestreaming", "livestreamed", "air", "airs", "airing",
        "aired", "perform", "performs", "performing", "performed", "play", "plays", "playing",
        "played", "record", "records", "recording", "recorded", "film", "films", "filming",
        "filmed", "capture", "captures", "capturing", "captured", "transmit", "transmits",
        "transmitting", "transmitted", "show", "shows", "showing", "showed", "shown", "try",
        "tries", "trying", "tried", "test", "tests", "testing", "tested", "run", "runs",
        "running", "ran", "demo", "demos", "demoing", "demoed", "experience", "experiences",
        "experiencing", "experienced",
    ];

    // Strong verb cues first
    if let Some(p) = ctx.prev() {
        if matches!(
            p,
            "to" | "will"
                | "can"
                | "could"
                | "would"
                | "should"
                | "may"
                | "might"
                | "must"
                | "do"
                | "does"
                | "did"
                | "don't"
                | "doesn't"
                | "didn't"
                | "i"
                | "you"
                | "we"
                | "they"
                | "who"
                | "still"
                | "used"
                | "long"
                | "where"
                | "how"
        ) || p.ends_with("'ll")
            || p.ends_with("'d")
        {
            return parse_arpa_seq(VERB);
        }
    }

    // Adverbial / object-complement "live" (/laɪv/), e.g.:
    // - "She performed live on stage."
    // - "You can hear me live." / "You can watch it live." / "Try it live in your browser."
    // - "We broadcast the concert live from Tokyo."
    // Guarded by `is_adverbial_live_next` so bare-infinitive verb complements like
    // "Watch them live their lives." stay /lɪv/, and causatives ("Let me live.", "Help it live.")
    // or prepositional phrases ("people like me live") never match.
    if is_adverbial_live_next(ctx.next()) {
        if let Some(p) = ctx.prev() {
            if DIRECT_ADVERBIAL_VERBS.contains(&p) {
                return parse_arpa_seq(ADJ);
            }
            if matches!(p, "me" | "us" | "him" | "her" | "it" | "them" | "this" | "that")
                && ctx.prev2().is_some_and(|v| OBJECT_COMPLEMENT_VERBS.contains(&v))
            {
                return parse_arpa_seq(ADJ);
            }
            if matches!(
                ctx.prev2(),
                Some("the" | "a" | "an" | "this" | "my" | "your" | "his" | "her" | "its" | "our" | "their")
            ) && ctx.prev3().is_some_and(|v| OBJECT_COMPLEMENT_VERBS.contains(&v))
            {
                return parse_arpa_seq(ADJ);
            }
        }
    }

    if let Some(n) = ctx.next() {
        if matches!(
            n,
            "in" | "on"
                | "at"
                | "with"
                | "by"
                | "near"
                | "here"
                | "there"
                | "alone"
                | "together"
                | "forever"
                | "happily"
                | "longer"
                | "through"
                | "without"
                | "off"
                | "up"
                | "down"
                | "out"
                | "under"
                | "above"
        ) {
            return parse_arpa_seq(VERB);
        }
    }

    const ADJ_NEXT: &[&str] = &[
        "music", "stream", "streaming", "streams", "show", "shows", "broadcast", "broadcasts",
        "concert", "concerts", "audience", "audiences", "band", "bands", "wire", "wires", "tv",
        "television", "radio", "video", "feed", "event", "events", "performance", "performances",
        "session", "sessions", "album", "recording", "chat", "coverage", "report", "update",
        "updates", "demo", "action", "ammunition", "ammo", "round", "rounds", "fire", "grenade",
        "bomb", "animal", "animals", "bait", "coral", "fish", "plant", "plants", "tree", "trees",
        "oak", "cable", "voltage", "current", "circuit", "data", "traffic", "environment", "site",
        "server", "production", "match", "game", "sports", "stage", "theater", "theatre",
    ];
    if let Some(n) = ctx.next() {
        if ADJ_NEXT.contains(&n) {
            return parse_arpa_seq(ADJ);
        }
    }

    if let Some(p) = ctx.prev() {
        if DIRECT_ADVERBIAL_VERBS.contains(&p)
            || matches!(
                p,
                "a" | "an" | "the" | "this" | "that" | "our" | "my" | "your" | "their" | "his" | "her"
            )
        {
            return parse_arpa_seq(ADJ);
        }
    }

    parse_arpa_seq(VERB)
}

fn disambiguate_present(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const NOUN_ADJ: &str = "P R EH1 Z AH0 N T";
    const VERB: &str = "P R IH0 Z EH1 N T";

    // Predicate adjective: "is/are/was/were/be/been/remain present"
    if let Some(p) = ctx.prev() {
        if matches!(
            p,
            "is" | "are"
                | "was"
                | "were"
                | "be"
                | "been"
                | "being"
                | "remain"
                | "remains"
                | "remained"
                | "still"
                | "always"
                | "also"
                | "not"
                | "all"
                | "both"
                | "everyone"
                | "those"
        ) && matches!(ctx.next(), None | Some("at" | "in" | "for" | "today" | "here" | "there" | "when"))
        {
            return parse_arpa_seq(NOUN_ADJ);
        }
    }

    disambiguate_noun_verb(ctx, NOUN_ADJ, VERB, false)
}

fn disambiguate_object(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const NOUN: &str = "AA1 B JH EH0 K T";
    const VERB: &str = "AH0 B JH EH1 K T";

    if ctx.next() == Some("to") && !is_noun_context(ctx) {
        return parse_arpa_seq(VERB);
    }
    disambiguate_noun_verb(ctx, NOUN, VERB, false)
}

fn disambiguate_refuse(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const NOUN: &str = "R EH1 F Y UW0 S";
    const VERB: &str = "R IH0 F Y UW1 Z";

    if let Some(n) = ctx.next() {
        if matches!(
            n,
            "collection"
                | "disposal"
                | "bin"
                | "bins"
                | "dump"
                | "heap"
                | "pile"
                | "piles"
                | "truck"
                | "trucks"
                | "site"
                | "pit"
                | "removal"
        ) {
            return parse_arpa_seq(NOUN);
        }
    }
    if is_noun_context(ctx) {
        return parse_arpa_seq(NOUN);
    }
    parse_arpa_seq(VERB)
}

fn disambiguate_desert(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const NOUN: &str = "D EH1 Z ER0 T";
    const VERB: &str = "D IH0 Z ER1 T";

    if is_noun_context(ctx) {
        return parse_arpa_seq(NOUN);
    }
    if is_verb_context(ctx) {
        return parse_arpa_seq(VERB);
    }
    parse_arpa_seq(NOUN)
}

fn disambiguate_close(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const ADJ: &str = "K L OW1 S";
    const VERB: &str = "K L OW1 Z";

    // Strong adj/adv cues
    if let Some(p) = ctx.prev() {
        if matches!(
            p,
            "very"
                | "so"
                | "too"
                | "quite"
                | "pretty"
                | "really"
                | "fairly"
                | "rather"
                | "extremely"
                | "dangerously"
                | "remarkably"
                | "surprisingly"
                | "how"
                | "as"
                | "get"
                | "gets"
                | "got"
                | "getting"
                | "stay"
                | "stays"
                | "stayed"
                | "keep"
                | "keeps"
                | "kept"
                | "stand"
                | "stands"
                | "stood"
                | "sit"
                | "sits"
                | "sat"
                | "come"
                | "comes"
                | "came"
                | "coming"
                | "be"
                | "is"
                | "are"
                | "was"
                | "were"
                | "been"
                | "feel"
                | "feels"
                | "felt"
                | "seem"
                | "seems"
                | "seemed"
                | "look"
                | "looks"
                | "looked"
                | "remain"
                | "remains"
                | "a"
                | "an"
                | "such"
                | "my"
                | "your"
                | "his"
                | "her"
                | "our"
                | "their"
                | "up"
        ) {
            return parse_arpa_seq(ADJ);
        }
    }
    if let Some(n) = ctx.next() {
        if matches!(
            n,
            "to" | "by"
                | "together"
                | "enough"
                | "friend"
                | "friends"
                | "call"
                | "range"
                | "quarters"
                | "contact"
                | "attention"
                | "look"
                | "tie"
                | "race"
                | "match"
                | "game"
                | "family"
                | "relative"
                | "relatives"
                | "relationship"
                | "ally"
                | "allies"
                | "proximity"
                | "inspection"
                | "scrutiny"
                | "combat"
                | "encounter"
                | "second"
                | "behind"
                | "at"
        ) {
            return parse_arpa_seq(ADJ);
        }
    }

    // Strong verb cues
    if let Some(n) = ctx.next() {
        if matches!(
            n,
            "the"
                | "a"
                | "this"
                | "that"
                | "my"
                | "your"
                | "his"
                | "her"
                | "our"
                | "their"
                | "all"
                | "both"
                | "down"
                | "out"
                | "off"
                | "it"
                | "them"
                | "door"
                | "doors"
                | "window"
                | "windows"
                | "eye"
                | "eyes"
                | "book"
                | "books"
                | "deal"
                | "gap"
                | "shop"
                | "store"
                | "account"
                | "case"
                | "meeting"
                | "session"
                | "curtain"
        ) {
            return parse_arpa_seq(VERB);
        }
    }
    if is_verb_context(ctx) {
        return parse_arpa_seq(VERB);
    }
    if ctx.prev().is_none() {
        // Imperative "Close it."
        return parse_arpa_seq(VERB);
    }

    parse_arpa_seq(ADJ)
}

fn disambiguate_wind(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const AIR: &str = "W IH1 N D";
    const COIL: &str = "W AY1 N D";

    if let Some(n) = ctx.next() {
        if matches!(n, "up" | "down" | "around" | "through" | "back" | "forward") {
            return parse_arpa_seq(COIL);
        }
        if matches!(
            n,
            "blew"
                | "blows"
                | "blowing"
                | "blown"
                | "speed"
                | "power"
                | "turbine"
                | "turbines"
                | "farm"
                | "energy"
                | "chill"
                | "storm"
                | "direction"
                | "gust"
                | "gusts"
                | "chime"
                | "chimes"
                | "tunnel"
                | "instrument"
                | "instruments"
                | "resistance"
        ) {
            return parse_arpa_seq(AIR);
        }
    }
    if is_verb_context(ctx) {
        return parse_arpa_seq(COIL);
    }
    if ctx.prev().is_none()
        && matches!(
            ctx.next(),
            Some("the" | "it" | "your" | "my" | "his" | "her" | "up" | "down")
        )
    {
        return parse_arpa_seq(COIL);
    }
    parse_arpa_seq(AIR)
}

fn disambiguate_tear(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const RIP: &str = "T EH1 R";
    const DROP: &str = "T IH1 R";

    if let Some(n) = ctx.next() {
        if matches!(
            n,
            "down" | "up" | "apart" | "off" | "out" | "open" | "away" | "through" | "into" | "at"
        ) {
            return parse_arpa_seq(RIP);
        }
        if matches!(
            n,
            "drop" | "drops" | "duct" | "gas" | "gland" | "stained" | "filled" | "jerker"
                | "streaked" | "rolled" | "fell" | "ran" | "trickled"
        ) {
            return parse_arpa_seq(DROP);
        }
    }
    if let Some(p) = ctx.prev() {
        if matches!(
            p,
            "shed"
                | "sheds"
                | "shedding"
                | "wipe"
                | "wiped"
                | "wiping"
                | "single"
                | "silent"
                | "salty"
                | "happy"
                | "bitter"
                | "crocodile"
        ) {
            return parse_arpa_seq(DROP);
        }
        if p == "and" && ctx.prev2() == Some("wear") {
            return parse_arpa_seq(RIP);
        }
    }
    if is_verb_context(ctx) {
        return parse_arpa_seq(RIP);
    }
    if ctx.prev() == Some("a") && ctx.next() == Some("in") {
        return parse_arpa_seq(RIP);
    }
    parse_arpa_seq(DROP)
}

fn disambiguate_minute(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const TIME: &str = "M IH1 N AH0 T";
    const TINY: &str = "M AY0 N UW1 T";

    const TINY_NEXT: &[&str] = &[
        "detail", "details", "amount", "amounts", "quantity", "quantities", "particle",
        "particles", "trace", "traces", "fraction", "fractions", "difference", "differences",
        "change", "changes", "portion", "scale", "size", "organism", "organisms", "creature",
        "creatures", "crack", "cracks", "flaw", "flaws", "error", "errors", "adjustment",
        "adjustments", "variation", "variations", "percentage", "margin", "degree", "fragments",
    ];
    if let Some(n) = ctx.next() {
        if TINY_NEXT.contains(&n) {
            return parse_arpa_seq(TINY);
        }
    }
    if let Some(p) = ctx.prev() {
        if matches!(
            p,
            "very"
                | "so"
                | "too"
                | "extremely"
                | "incredibly"
                | "remarkably"
                | "vanishingly"
                | "most"
                | "more"
                | "less"
                | "rather"
                | "quite"
        ) {
            return parse_arpa_seq(TINY);
        }
    }
    parse_arpa_seq(TIME)
}

fn disambiguate_use(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const NOUN: &str = "Y UW1 S";
    const VERB: &str = "Y UW1 Z";

    if let Some(p) = ctx.prev() {
        if matches!(
            p,
            "make" | "makes" | "made" | "making" | "put" | "puts" | "putting" | "good" | "great"
                | "best" | "full" | "wide" | "heavy" | "daily" | "regular" | "common" | "frequent"
                | "personal" | "commercial" | "public" | "private" | "proper" | "fair" | "safe"
                | "single" | "double" | "dual" | "end" | "drug" | "land" | "water" | "energy"
                | "data" | "no" | "little" | "much"
        ) {
            return parse_arpa_seq(NOUN);
        }
    }
    if is_noun_context(ctx) {
        return parse_arpa_seq(NOUN);
    }
    if is_verb_context(ctx) || ctx.prev().is_none() {
        return parse_arpa_seq(VERB);
    }
    parse_arpa_seq(VERB)
}

fn disambiguate_house(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const NOUN: &str = "HH AW1 S";
    const VERB: &str = "HH AW1 Z";

    if is_verb_context(ctx) && ctx.next().is_some() {
        if let Some(n) = ctx.next() {
            if !matches!(n, "is" | "was" | "has" | "had" | "in" | "on" | "at" | "of") {
                return parse_arpa_seq(VERB);
            }
        }
    }
    parse_arpa_seq(NOUN)
}

fn disambiguate_polish(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const NATION: &str = "P OW1 L IH0 SH";
    const SHINE: &str = "P AA1 L IH0 SH";

    let starts_upper = ctx
        .surface
        .chars()
        .next()
        .is_some_and(|c| c.is_ascii_uppercase());
    if starts_upper {
        // Sentence-initial imperative ("Polish the shoes") -> shine
        if ctx.idx == 0
            && matches!(
                ctx.next(),
                Some("the" | "my" | "your" | "his" | "her" | "our" | "their" | "it" | "them" | "up" | "off")
            )
        {
            return parse_arpa_seq(SHINE);
        }
        return parse_arpa_seq(NATION);
    }
    parse_arpa_seq(SHINE)
}

fn disambiguate_bow(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const RIBBON: &str = "B OW1";
    const BEND: &str = "B AW1";

    if let Some(n) = ctx.next() {
        if matches!(
            n,
            "down" | "out" | "to" | "before" | "low" | "deeply" | "his" | "her" | "my" | "your"
                | "their" | "our" | "heads" | "head" | "of"
        ) {
            return parse_arpa_seq(BEND);
        }
        if matches!(n, "and" | "tie" | "ties" | "string" | "strings" | "hunter" | "hunting" | "legged")
        {
            return parse_arpa_seq(RIBBON);
        }
    }
    if let Some(p) = ctx.prev() {
        if matches!(p, "take" | "took" | "taking" | "deep" | "low" | "curtain") {
            return parse_arpa_seq(BEND);
        }
        if p == "a" && matches!(ctx.prev2(), Some("take" | "took" | "taking")) {
            return parse_arpa_seq(BEND);
        }
    }
    if is_verb_context(ctx) {
        return parse_arpa_seq(BEND);
    }
    parse_arpa_seq(RIBBON)
}

fn disambiguate_bass(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const MUSIC: &str = "B EY1 S";
    const FISH: &str = "B AE1 S";

    const FISH_CUES: &[&str] = &[
        "fish", "fishing", "lake", "river", "pond", "caught", "catch", "catching", "largemouth",
        "smallmouth", "striped", "sea", "freshwater", "saltwater", "trout", "salmon", "pike",
        "perch", "catfish", "carp", "angler", "anglers", "bait", "lure", "lures", "rod", "reel",
        "fillet", "filet", "grilled", "baked", "fried", "seared", "steamed", "dinner", "eat",
        "ate", "eating", "cooked", "cooking",
    ];
    if ctx.window_contains(5, 5, FISH_CUES) {
        return parse_arpa_seq(FISH);
    }
    parse_arpa_seq(MUSIC)
}

fn disambiguate_row(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const LINE: &str = "R OW1";
    const ARGUMENT: &str = "R AW1";

    if let Some(p) = ctx.prev() {
        if matches!(
            p,
            "bitter" | "furious" | "heated" | "noisy" | "loud" | "blazing" | "diplomatic"
                | "domestic" | "nasty" | "fierce" | "angry" | "terrible" | "awful"
        ) {
            return parse_arpa_seq(ARGUMENT);
        }
    }
    if matches!(ctx.next(), Some("over" | "about" | "erupted" | "broke" | "flared"))
        && matches!(ctx.prev(), Some("a" | "the" | "big" | "huge" | "major" | "public" | "political" | "family"))
    {
        return parse_arpa_seq(ARGUMENT);
    }
    parse_arpa_seq(LINE)
}

fn disambiguate_wound(ctx: &WordContext<'_>) -> Option<Vec<Phone>> {
    const INJURY: &str = "W UW1 N D";
    const COILED: &str = "W AW1 N D";

    if let Some(n) = ctx.next() {
        if matches!(n, "up" | "down" | "around" | "through" | "back" | "its") {
            return parse_arpa_seq(COILED);
        }
    }
    if let Some(p) = ctx.prev() {
        if matches!(p, "tightly" | "loosely") {
            return parse_arpa_seq(COILED);
        }
    }
    if is_noun_context(ctx) {
        return parse_arpa_seq(INJURY);
    }
    if let Some(p) = ctx.prev() {
        if matches!(p, "he" | "she" | "it" | "i" | "we" | "they" | "you")
            && matches!(ctx.next(), Some("the" | "a" | "my" | "his" | "her" | "up" | "down" | "around"))
        {
            return parse_arpa_seq(COILED);
        }
    }
    parse_arpa_seq(INJURY)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn to_arpa(phones: &[Phone]) -> Vec<String> {
        phones.iter().map(|p| p.to_arpa()).collect()
    }

    #[test]
    fn homograph_disambiguation_basics() {
        // read: present vs past
        let w1 = ["i", "will", "read", "the", "book"];
        let c1 = WordContext {
            surface: "read",
            lower: "read",
            idx: 2,
            words_lower: &w1,
            prev_is_punct: false,
            next_is_punct: false,
        };
        assert_eq!(to_arpa(&disambiguate_homograph(&c1).unwrap()), vec!["R", "IY1", "D"]);

        let w2 = ["i", "read", "the", "book", "yesterday"];
        let c2 = WordContext {
            surface: "read",
            lower: "read",
            idx: 1,
            words_lower: &w2,
            prev_is_punct: false,
            next_is_punct: false,
        };
        assert_eq!(to_arpa(&disambiguate_homograph(&c2).unwrap()), vec!["R", "EH1", "D"]);

        // Polish vs polish
        let w3 = ["the", "polish", "language"];
        let c3 = WordContext {
            surface: "Polish",
            lower: "polish",
            idx: 1,
            words_lower: &w3,
            prev_is_punct: false,
            next_is_punct: false,
        };
        assert_eq!(
            to_arpa(&disambiguate_homograph(&c3).unwrap()),
            vec!["P", "OW1", "L", "IH0", "SH"]
        );

        let w4 = ["nail", "polish"];
        let c4 = WordContext {
            surface: "polish",
            lower: "polish",
            idx: 1,
            words_lower: &w4,
            prev_is_punct: false,
            next_is_punct: false,
        };
        assert_eq!(
            to_arpa(&disambiguate_homograph(&c4).unwrap()),
            vec!["P", "AA1", "L", "IH0", "SH"]
        );
    }
}
