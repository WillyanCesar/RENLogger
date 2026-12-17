package br.redlogger

internal data class QuickLabel(val group: String, val title: String)

private val shortcuts = buildMap {
    fun add(group: String, title: String, vararg fields: String) {
        fields.forEach { put(it.lowercase(), QuickLabel(group, title)) }
    }
    val locks = "Travas e acesso"
    add(locks, "Travamento automático por velocidade ou posição P", "AUTO_LOCK_WITH_SPEED_OR_PRANGE_CF")
    add(locks, "Travamento automático · estado inicial", "AUTO_LOCK_ACTIVATION_INITIAL_CF")
    add(locks, "Travamento em movimento", "PLANT_LOCK_WITH_SPEED_CF", "PLANT_LOCK_W_SPEED_CF", "Verrouillage en roulant")
    add(locks, "Destravamento seletivo da porta", "SINGLE_DOOR_OPENING_CF")
    add(locks, "Retravamento automático por tempo", "AUTO_RELOCK_BY_TIMEOUT_CF")
    add(locks, "Tempo para retravamento", "AUTO_RELOCK_TIMEOUT_TM_CF")
    add(locks, "Sinal luminoso ao destravar", "UNLOCK_FLASHERS_FEEDBACK_CF")
    add(locks, "Sinal luminoso ao travar", "LOCK_FLASHERS_FEEDBACK_CF")
    val lighting = "Iluminação e sinalização"
    add(lighting, "Seta de conforto · número de piscadas", "MOTORWAY_FLASH_NB_CF",
        "Flashers_Calib.NUMBER_PULSE_TURN_TP", "Flashers Calibration.NUMBER_PULSE_TURN_TP")
    add(lighting, "Seta de conforto", "Flashers_Config.MOTORWAY_FLASHING_INDICATORS_CF",
        "Flashers Configuration.MOTORWAY_FLASHING_INDICATORS_CF")
    add(lighting, "Follow Me Home · iluminação de acompanhamento", "FOLLOW_ME_HOME_CF", "Nbx_FOLLOW_ME_HOME_CF")
    add(lighting, "Tempo do Follow Me Home", "FOLLOW_ME_HOME_TM_CF", "FOLLOW_ME_HOME_TIMEOUT_TM_CF")
    add(lighting, "Iluminação de boas-vindas", "WELCOME_CF")
    add(lighting, "Luzes de cortesia nas boas-vindas", "WELCOME_WITH_PUDDLE_CF_S")
    add(lighting, "Iluminação ambiente durante o dia", "AMBIENT_LIGHT_FORCED_BY_DAY_CF")
    add(lighting, "Lanternas traseiras com luz diurna", "REAR_TAIL_W_DRL_CF")
    add(lighting, "Luzes diurnas", "DRL_CF", "DAY_RUNNING_LIGHT_CF", "Feux de jour")
    val wipers = "Limpadores"
    add(wipers, "Presença do limpador traseiro", "REAR_WIPER_CF", "Essuie vitre arrière", "Essuie-vitre arrière")
    add(wipers, "Limpador traseiro ao engatar a ré", "REAR_WIPER_WITH_REVERSE_CF")
    add(wipers, "Tempo de ciclo do limpador traseiro", "REAR_WIPER_CYCLE_TM_CF")
    add(wipers, "Varredura adicional após a lavagem traseira", "REAR_DROP_WIPE_CF")
    add(wipers, "Intervalo dinâmico do limpador traseiro", "REAR_WIPER_DYNAMIC_INT_CF")
    add("Conforto", "Rebatimento automático dos retrovisores", "AUTO_FOLDING_ACTIVATION_CF")
    add("Conforto", "Subida do vidro com um toque", "impulsionnel_monte")
    add("Conforto", "Descida do vidro com um toque", "impulsionnel_descente")
    add("Conforto", "Climatização automática", "AUTO_AC_CF", "Automatic Air Conditioning")
    add("Conforto", "Tempo para rebater os retrovisores", "AUTOMATIC_FOLDING_DELAY_TM_CF")
    add("Conforto", "Tempo para abrir os retrovisores", "AUTOMATIC_UNFOLDING_DELAY_TM_CF")
    add("Climatização", "Presença de bancos aquecidos", "CH_WithSeatsHeating")
    add("Climatização", "Aquecimento do para-brisa · circuito 1", "CL_WithWindshieldHeating1")
    add("Climatização", "Aquecimento do para-brisa · circuito 2", "CL_WithWindshieldHeating2")
    add("Climatização", "Região climática", "ClimatArea")
    val cluster = "Painel e computador de bordo"
    add(cluster, "Idioma do painel", "Language_CF", "Langue")
    add(cluster, "Unidade de temperatura", "TemperatureUnit_CF", "Unité de température")
    add(cluster, "Temperatura externa", "ExternalTemperature_CF")
    add(cluster, "Sequência de boas-vindas", "WelcomeSequenceInhibition_CF")
    add(cluster, "Luminosidade diurna do HUD", "Config General_DayLuminosityDefaultValue")
    add(cluster, "Luminosidade noturna do HUD", "Config General_NightLuminosityDefaultValue")
    add(cluster, "Brilho do HUD", "User_1 setting(Brightness)")
    val media = "Multimídia e estacionamento"
    add(media, "Câmera de ré", "Rear view camera", "RearViewCamera_CF", "RVC_CF", "Caméra de recul", "RVC.CNF_RVC_RVCpresent", "RVC.Present")
    add(media, "Linhas dinâmicas da câmera de ré", "RVC.CNF_RVC_DynGuidelines")
    add(media, "Linhas fixas da câmera de ré", "RVC.CNF_RVC_StaticGuidelines")
    add(media, "Tempo de exibição após sair da ré", "RVC.CNF_RVC_Delay_RearViewDeactRearGear")
    add(media, "Comandos do volante", "Steering Wheel Control", "SteeringWheelControl_CF")
    add(media, "Volume máximo ao ligar", "MULTIMEDIA.CNF_MULTIMEDIA_AUDIO_MaxVolumeStartup")
    add(media, "Volume de boas-vindas", "MULTIMEDIA.CNF_MULTIMEDIA_AUDIO_WelcomeSequenceVolume")
    for (level in 1..7) {
        add(media, "Sensor dianteiro · volume $level", "cfg.FrontBuzzerVolume.Level${level}Volume")
        add(media, "Sensor traseiro · volume $level", "cfg.RearBuzzerVolume.Level${level}Volume")
    }
    add(media, "Volume do auxílio de estacionamento", "ParkingVolume_CF", "Parking assist volume")
}

internal fun quickLabel(field: String): QuickLabel? {
    shortcuts[field.lowercase()]?.let { return it }
    val suffix = field.substringAfter('.', "")
    return when {
        field.startsWith("DisplayableLanguage_") -> QuickLabel("Idiomas do menu", suffix.replace('.', ' '))
        field.startsWith("ClusterUserSetMenu_") || field.startsWith("HMI.CNF_HMI_ACCESS_MPU_") ||
            field.startsWith("HMI config.cf_MPU_") -> {
            val item = field.substringAfter("MPU_", suffix)
            val title = when (item.lowercase()) {
                "rearwiper" -> "Limpador traseiro"
                "autolockup" -> "Travamento automático"
                "auto_relockactivation", "autorelock" -> "Retravamento automático"
                else -> item.replace('_', ' ')
            }
            QuickLabel("Opções no menu do veículo", "Exibir no menu · $title")
        }
        else -> null
    }
}

internal data class QuickFunction(val name: String, val label: QuickLabel, val read: DdtRead?,
    val config: DdtConfiguration?, val ambiguous: Boolean, val screens: List<DdtScreen>)

internal fun quickFunctions(reader: DdtReader, configurations: List<DdtConfiguration>,
    screens: Collection<DdtScreen> = emptyList()): List<QuickFunction> {
    val reads = reader.reads.flatMap { read -> read.fields.keys.map { it to read } }.groupBy({ it.first }, { it.second })
    val names = reads.keys + reader.quickWriteFields() + configurations.map { it.field }
    return names.mapNotNull { name ->
        val label = quickLabel(name) ?: return@mapNotNull null
        val config = configurations.singleOrNull { it.field == name }
        val candidates = reads[name].orEmpty().distinctBy { it.requestHex }
        val read = config?.read ?: candidates.singleOrNull()
        val related = screens.filter { screen -> (screen.inputs + screen.displays).any { it.name == name } }
        QuickFunction(name, label, read, config, read == null && candidates.size > 1, related)
    }.sortedWith(compareBy({ it.label.group }, { it.label.title }, { it.name }))
}
