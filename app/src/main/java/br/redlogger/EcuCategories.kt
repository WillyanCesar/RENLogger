package br.redlogger

internal const val otherEcuCategory = "99_Outros"

private val ecuCategories = buildMap {
    listOf("Injection", "ECM_29", "ECM", "Injection NISSAN", "EMCU", "EVAP_29b", "GPL", "MC HEV FSCM", "UDM", "UDM_29b", "SCRCM").forEach {
        put(it, "01_Motor_Injecao_e_Emissoes")
    }
    listOf("(H) EVC-HCM-VCM_29b", "(H) EVC", "(H)EVC", "(H)EVC-HCM-VCM_29b", "EVC", "EVC-HCM-VCM_29b", "LBC (HEV)_29b", "LBC2_29b", "LBC", "LBC2", "LIB 12V", "BAT", "LBC (HEV) CPC", "LBC (HEV)", "BMS Master", "LBC_29bits", "Interface CAN BAT", "IBS", "LBC (EV)", "INV-ME_29b", "PEB", "SSG", "HVSG_29bits", "BSG 48v", "INVHSG", "INVME", "LNG-SSG_29b", "Onduleur", "HSG-LNG-SSG_29b", "INV-RE1_29b", "Superviseur-DCDC_29b", "BCB-OBC_29b", "PLC/PLGW", "BCB", "DCDC Converter", "Superviseur-DCDC", "PLC-PLGW", "VCCU", "Superviseur", "CHADeMo", "DCDC", "BCB-OCB_29b", "VSP", "BEV - SRVM").forEach {
        put(it, "02_EV_HEV_Bateria_e_Carregamento")
    }
    listOf("BVA", "AT_29b", "TCM", "AT", "AT/CVT", "AT-CVT", "AT_CVT", "Embrayage piloté", "SCU", "Shift by wire", "e-ShiftAct", "4WD", "DIFF LOCK", "TCASE").forEach {
        put(it, "03_Transmissao_Tracao_e_Seletor")
    }
    listOf("ABS-VDC", "ABS-VDC_29b", "ABS-VDC - ABS-ESP", "ABS", "E-ACT-EBA_29b", "UBP", "Frein de parking électrique", "APB", "EPARK", "Direction assistée", "EPS", "4WS", "IDM", "IDM-CDM", "CDM", "DMC", "ESUS/VADA", "Suspension pilotée", "TPMS", "Pression pneus").forEach {
        put(it, "04_Freios_Direcao_Suspensao_e_Chassi")
    }
    listOf("FCAM", "ACC", "ADAS-Sub", "FRRAD", "RADAR", "TSR_FRONTCAM", "ADAS Insulator", "ADAS", "ADAS_sub(ADCU)", "ADAS-sub", "FrCAMERA", "FrCamera", "HNS", "LDW", "Régulateur de vitesse (ISO 8)", "SOW Right", "SOW Left", "SOW Rear Left", "SOW Rear Right", "BSW", "SOW_left", "SOW Front Left", "SOW Front Right", "SOW_Right", "SOW_right", "Aide au parking", "AVM", "Parking Sonar", "SVS", "RSNR", "Rear View Cam", "SONAR").forEach {
        put(it, "05_ADAS_Cameras_Radares_e_Estacionamento")
    }
    listOf("Airbag", "Airbag-SRS", "AB-SRS", "ACU", "SR", "CSHV", "ODS_DDL2", "MSB").forEach {
        put(it, "06_Seguranca_Passiva_Airbag_e_Colisao")
    }
    listOf("ADB-LCU", "ADB-L", "ADB-R", "Lampes à décharge", "RIGHT_HEAD_LAMP", "LEFT_HEAD_LAMP", "HLL_DDL2", "HLS", "Lampes à décharge 84", "Lampes à décharge à droite 84", "Lampes à décharge à gauche 84").forEach {
        put(it, "07_Iluminacao_Farois")
    }
    listOf("BCM", "UCBIC/BFR", "UCH", "UCBIC ISO8", "PIU Master", "UCH2", "USM", "EMM", "UPC", "UPC-EMM", "HFM", "BLE VK", "AAM", "CANAdapter", "CAN Adapter - BAC", "IKEY", "HFModule", "TIR - décodeur", "Transpondeur", "Transpondeur (ISO8)", "LDCM", "RDCM", "PDCM", "RDCM/Magic Folding", "DCM", "DDCM", "PBD", "PBD-PTL", "ADP", "DSMU_ADP", "Drive Position", "Memo siège", "MemoSeatPassenger - LDCM", "PSCU_ADP", "Pilotage capote", "TCU").forEach {
        put(it, "08_Carroceria_Acesso_Portas_Bancos_e_Energia")
    }
    listOf("HVAC", "Climatisation", "ClimBox", "ClimBox_GEN4", "HVAC 2", "ClimBox_GEN4_SW6", "HVAC_Manual", "Chaudière", "Additional Heater").forEach {
        put(it, "09_Climatizacao_e_Aquecimento")
    }
    listOf("Tableau de bord", "TDB", "Cluster", "METER", "METER(12.3inch)", "Controlographe", "METER-Sub", "Tachometer", "METER2", "HMD", "HUD2", "SCCM", "SWSP", "SCCM_29").forEach {
        put(it, "10_Painel_HUD_e_Comandos_Volante")
    }
    listOf("Audio", "Audio - Audio Unit", "AAU -Audio Amplifier Unit", "AAU", "AMP", "ANC", "PCU CP3", "Synthèse de la parole", "HU", "HeadUnit", "Head Unit", "C-Display", "ITM(A-IVI)", "C-Box", "Central Display Module", "HFCK", "ITM(LowDA)", "Navigation-UCC-ITM", "Navigation", "navigation", "NAVI", "NAV", "HD-MAP", "LCN", "ASBMD", "CTRL", "TPAD", "CCU", "Touchpad, Telephone Key pad", "DCM Renault", "WCGS", "AIVC", "HERMES", "Emergency Service", "DCM Nissan", "WSU", "eCALL").forEach {
        put(it, "11_Multimidia_Audio_Navegacao_e_Conectividade")
    }
    listOf("CAN", "CAN2", "MIU", "SignalConverterUnit", "CCGW", "S-GW3", "S-GW4", "HMI GateWay", "GATEWAY", "GW", "S-GW", "S-GW2", "Engineering").forEach {
        put(it, "12_Redes_CAN_Gateways_e_Engenharia")
    }
}

internal fun ecuCategory(group: String): String = ecuCategories[group] ?: otherEcuCategory

internal fun ecuCategoryLabel(key: String): String = when (key.substringBefore('_')) {
    "01" -> "Motor, injeção e emissões"
    "02" -> "EV / HEV, bateria e carregamento"
    "03" -> "Transmissão, tração e seletor"
    "04" -> "Freios, direção e chassi"
    "05" -> "ADAS, câmeras e estacionamento"
    "06" -> "Airbag e segurança passiva"
    "07" -> "Iluminação e faróis"
    "08" -> "Carroceria, portas e acesso"
    "09" -> "Climatização e aquecimento"
    "10" -> "Painel, HUD e comandos"
    "11" -> "Multimídia e conectividade"
    "12" -> "Redes CAN e gateways"
    "99" -> "Outros"
    else -> key
}
