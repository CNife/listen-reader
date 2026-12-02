package com.cnife.listenreader.model

enum class TtsVendor(val displayName: String) {
    STEPFUN("StepFun"),
    QWEN("千问"),
    SELF("自建"),
}

object TtsModels {
    const val MINI = "step-tts-mini"
    const val QWEN_FLASH = "qwen-audio-3.0-tts-flash"
    const val SELF = "self-qwen3-tts"
    const val DEFAULT = MINI
    val ALL = listOf(MINI, QWEN_FLASH, SELF)

    fun vendorOf(model: String): TtsVendor = when (model) {
        QWEN_FLASH -> TtsVendor.QWEN
        SELF -> TtsVendor.SELF
        else -> TtsVendor.STEPFUN
    }

    fun modelFor(vendor: TtsVendor): String = when (vendor) {
        TtsVendor.STEPFUN -> MINI
        TtsVendor.QWEN -> QWEN_FLASH
        TtsVendor.SELF -> SELF
    }

    fun normalize(model: String?): String =
        if (model != null && model in ALL) model else DEFAULT
}

data class VoiceCatalogEntry(
    val id: String,
    val name: String,
    val subtitle: String = "",
)

object Voices {
    const val WENROU = "wenrounvsheng"
    const val CIXING = "cixingnansheng"
    const val YUANQI = "yuanqishaonv"
    const val LINJIA = "linjiajiejie"
    const val LONGANHUAN = "longanhuan_v3.6"
    const val LONGANFENGYUE = "longanfengyue"
    const val LOONGJOHN = "loongjohn"
    const val DEFAULT = WENROU
    const val SERENA = "serena"
    const val VIVIAN = "vivian"
    const val UNCLE_FU = "uncle_fu"
    const val DYLAN = "dylan"
    const val ERIC = "eric"
    const val RYAN = "ryan"
    const val AIDEN = "aiden"
    const val ONO_ANNA = "ono_anna"
    const val SOHEE = "sohee"

    val STEPFUN_MINI_VOICES: List<VoiceCatalogEntry> = listOf(
        VoiceCatalogEntry(WENROU, "温柔女声", "有声书、情感陪伴"),
        VoiceCatalogEntry(CIXING, "磁性男声", "有声书、情感陪伴"),
        VoiceCatalogEntry(YUANQI, "元气少女", "有声书、情感陪伴、语音助手"),
        VoiceCatalogEntry(LINJIA, "邻家姐姐", "口播、情感陪伴、语音助手、视频配音"),
        VoiceCatalogEntry("elegantgentle-female", "气质温婉", "客服、口播、教育与培训、情感陪伴"),
        VoiceCatalogEntry("livelybreezy-female", "活力轻快", "情感陪伴、客服、教育与培训、营销"),
        VoiceCatalogEntry("wenrounansheng", "温柔男声", "口播、情感陪伴、客服、教育与培训"),
        VoiceCatalogEntry("wenrougongzi", "温柔公子", "情感陪伴、有声书"),
        VoiceCatalogEntry("yuanqinansheng", "元气男声", "有声书、口播、客服"),
        VoiceCatalogEntry("jingdiannvsheng", "经典女声", "客服、情感陪伴"),
        VoiceCatalogEntry("wenroushunv", "温柔熟女", "客服、口播、教育与培训"),
        VoiceCatalogEntry("tianmeinvsheng", "甜美女声", "情感陪伴、客服"),
        VoiceCatalogEntry("qingchunshaonv", "清纯少女", "客服、语音助手"),
        VoiceCatalogEntry("zhengpaiqingnian", "正派青年", "营销、有声书"),
        VoiceCatalogEntry("qingniandaxuesheng", "青年大学生", "口播"),
        VoiceCatalogEntry("boyinnansheng", "播音男声", "有声书、口播"),
        VoiceCatalogEntry("ruyananshi", "儒雅男士", "有声书、情感陪伴、口播、语音助手"),
        VoiceCatalogEntry("shenchennanyin", "深沉男音", "情感陪伴、有声书"),
        VoiceCatalogEntry("qinqienvsheng", "亲切女声", "口播"),
        VoiceCatalogEntry("jilingshaonv", "机灵少女", "语音助手、口播"),
        VoiceCatalogEntry("ruanmengnvsheng", "软萌女声", "情感陪伴、语音助手、视频配音"),
        VoiceCatalogEntry("youyanvsheng", "优雅女声", "视频配音"),
        VoiceCatalogEntry("lengyanyujie", "冷艳御姐", "视频配音"),
        VoiceCatalogEntry("shuangkuaijiejie", "爽快姐姐", "口播"),
        VoiceCatalogEntry("wenjingxuejie", "文静学姐", "口播"),
        VoiceCatalogEntry("linjiameimei", "邻家妹妹", "视频配音、口播、语音助手"),
        VoiceCatalogEntry("zhixingjiejie", "知性姐姐", "视频配音、口播、语音助手"),
    )

    val QWEN_FLASH_VOICES: List<VoiceCatalogEntry> = listOf(
        VoiceCatalogEntry(LONGANFENGYUE, "龙安风悦", "自然亲切女声 · 中英"),
        VoiceCatalogEntry("longanyuanfei", "龙安元妃", "高傲妃子女声 · 中英"),
        VoiceCatalogEntry("longanlingxi", "龙安灵希", "可爱甜美女声 · 中英"),
        VoiceCatalogEntry("longanxiaoxin", "龙安小昕", "亲切活泼女声 · 中英"),
        VoiceCatalogEntry(LONGANHUAN, "龙安欢", "知性陪伴女声 · 中英"),
        VoiceCatalogEntry("longjielidou_v3.6", "龙杰力豆", "天真男童 · 中英"),
        VoiceCatalogEntry("longpaopao_v3.6", "龙泡泡", "软糯可爱女童 · 中英"),
        VoiceCatalogEntry("longhuohuo_v3.6", "龙火火", "顽皮少年男声 · 中英"),
        VoiceCatalogEntry("longchuanshu_v3.6", "龙川叔", "川普大叔男声 · 中英"),
        VoiceCatalogEntry("loongmary", "loongmary", "温暖英音女声 · 仅英文"),
        VoiceCatalogEntry("loongeva_v3.6", "loongeva", "高智美音女声 · 仅英文"),
        VoiceCatalogEntry(LOONGJOHN, "loongJohn", "沉稳亲切美音男声 · 仅英文"),
    )

    val SELF_QWEN_VOICES: List<VoiceCatalogEntry> = listOf(
        VoiceCatalogEntry(SERENA, "Serena", "温和年轻女声 · 中文（默认）"),
        VoiceCatalogEntry(VIVIAN, "Vivian", "明亮年轻女声 · 中文"),
        VoiceCatalogEntry(UNCLE_FU, "Uncle Fu", "低沉醇厚男声 · 中文"),
        VoiceCatalogEntry(DYLAN, "Dylan", "京腔青年男声 · 中文"),
        VoiceCatalogEntry(ERIC, "Eric", "川腔男声 · 中文"),
        VoiceCatalogEntry(RYAN, "Ryan", "节奏感男声 · 英文"),
        VoiceCatalogEntry(AIDEN, "Aiden", "阳光美音男声 · 英文"),
        VoiceCatalogEntry(ONO_ANNA, "Ono Anna", "轻快日语女声 · 日语"),
        VoiceCatalogEntry(SOHEE, "Sohee", "温暖韩语女声 · 韩语"),
    )

    val CATALOG: List<VoiceCatalogEntry> =
        STEPFUN_MINI_VOICES + QWEN_FLASH_VOICES + SELF_QWEN_VOICES
    val DISPLAY: Map<String, String> = CATALOG.associate { it.id to it.name }

    fun entriesForModel(model: String): List<VoiceCatalogEntry> = when (TtsModels.vendorOf(model)) {
        TtsVendor.QWEN -> QWEN_FLASH_VOICES
        TtsVendor.STEPFUN -> STEPFUN_MINI_VOICES
        TtsVendor.SELF -> SELF_QWEN_VOICES
    }

    fun forModel(model: String): List<String> = entriesForModel(model).map { it.id }

    fun defaultForModel(model: String): String = when (TtsModels.vendorOf(model)) {
        TtsVendor.QWEN -> LONGANHUAN
        TtsVendor.STEPFUN -> WENROU
        TtsVendor.SELF -> SERENA
    }

    fun normalizeForModel(model: String, voice: String?): String {
        val allowed = forModel(model)
        return if (voice != null && voice in allowed) voice else defaultForModel(model)
    }
}

object LlmDefaults {
    const val ENDPOINT = "https://openrouter.ai/api/v1"
    const val MODEL = "openai/gpt-4.1-mini"
}

object StepFunDefaults {
    const val BASE_URL = "https://api.stepfun.com/v1"
    const val SAMPLE_RATE = 24000
}

object QwenDefaults {
    const val BASE_URL = "https://maas.qianwenaiapi.com/api/v1"
    const val SAMPLE_RATE = 24000
}

object SelfDefaults {
    const val BASE_URL = "https://tts-server.cnife.cn"
    const val MODEL = "qwen3-tts-1.7b"
}
