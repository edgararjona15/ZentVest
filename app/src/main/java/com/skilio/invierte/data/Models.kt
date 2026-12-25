package com.skilio.invierte.data

import kotlin.math.pow
import kotlin.random.Random

data class PricePoint(
    val date: String,
    val price: Double,
    /** Epoch milliseconds when this point was observed. Zero means legacy/simulated data. */
    val timestamp: Long = 0L
)

data class AssetCategory(
    val id: String,
    val name: String,
    val colorHex: String
)

data class RateChange(
    val rate: Double,
    val startDate: String // "dd-MM-yyyy"
)

data class Asset(
    val id: String,
    val name: String,
    val ticker: String,
    val category: String,
    val type: String,
    val price: Double,
    val annualReturn: Double,
    val description: String,
    val history: List<PricePoint>,
    val yahooSymbol: String,
    val rateHistory: List<RateChange> = emptyList()
)

data class Transaction(
    val id: String,
    val assetId: String,
    val type: String, // "buy" or "sell"
    val amount: Double,
    val units: Double,
    val price: Double,
    val source: String,
    val broker: String, // Added!
    val date: String,
    val fees: Double = 0.0,
    val taxes: Double = 0.0
)

data class DcaPlan(
    val id: String,
    val assetId: String,
    val amount: Double,
    val frequency: String,
    val source: String,
    val startDate: String
)

data class FinancialGoal(
    val id: String,
    val name: String,
    val targetAmount: Double,
    val targetDate: String,
    val monthlyContribution: Double,
    val linkedCategory: String? = null,
    val createdAt: String
)

data class DividendEntry(
    val id: String,
    val assetId: String,
    val grossAmount: Double,
    val withholdingTax: Double,
    val currency: String,
    val date: String,
    val reinvested: Boolean = false
)

data class RiskOption(
    val text: String,
    val points: Int
)

data class RiskQuestion(
    val id: Int,
    val question: String,
    val options: List<RiskOption>
)

data class SimResult(
    val lumpSumTotal: Double,
    val dcaTotal: Double,
    val totalInvested: Double
)

// --- CONFIGURATION ---

val ASSET_CATEGORIES = listOf(
    AssetCategory("global", "Renta Variable Global", "#3B82F6"),
    AssetCategory("us", "Renta Variable EE. UU.", "#6366F1"),
    AssetCategory("fija", "Renta fija", "#10B981"),
    AssetCategory("metales", "Metales", "#FBBF24"),
    AssetCategory("cripto", "Cripto", "#A855F7")
)

val IDEAL_PORTFOLIOS = mapOf(
    "conservador" to mapOf("global" to 15.0, "us" to 5.0, "fija" to 75.0, "metales" to 5.0, "cripto" to 0.0),
    "equilibrado" to mapOf("global" to 35.0, "us" to 20.0, "fija" to 35.0, "metales" to 5.0, "cripto" to 5.0),
    "agresivo" to mapOf("global" to 45.0, "us" to 30.0, "fija" to 10.0, "metales" to 5.0, "cripto" to 10.0)
)

// Simulate price history helper (5 years)
fun generateHistory(basePrice: Double, trend: Double, volatility: Double): List<PricePoint> {
    var currentPrice = basePrice * 0.5
    val data = mutableListOf<PricePoint>()
    val random = Random(basePrice.hashCode()) // Unique seed per asset to make lines differ
    
    val months = listOf("Ene", "Feb", "Mar", "Abr", "May", "Jun", "Jul", "Ago", "Sep", "Oct", "Nov", "Dic")
    val cal = java.util.Calendar.getInstance()
    cal.add(java.util.Calendar.MONTH, -59) // Go back 59 months to start the 60-month timeline
    
    for (i in 0 until 60) {
        val isUp = random.nextDouble() > 0.45
        val change = random.nextDouble() * volatility * (if (isUp) 1.0 else -1.0)
        currentPrice = currentPrice * (1.0 + change + trend / 12.0)
        
        val monthIdx = cal.get(java.util.Calendar.MONTH)
        val yearStr = cal.get(java.util.Calendar.YEAR).toString().substring(2) // e.g. "26"
        val dateLabel = "${months[monthIdx]} $yearStr"
        data.add(PricePoint(dateLabel, currentPrice))
        
        cal.add(java.util.Calendar.MONTH, 1)
    }
    
    // Set last element to exactly basePrice
    if (data.isNotEmpty()) {
        data[data.size - 1] = PricePoint(data.last().date, basePrice)
    }
    return data
}

val ASSETS_DB = listOf(
    // RENTA VARIABLE GLOBAL (26 activos)
    Asset("msci", "MSCI World Core ETF", "EUNL", "global", "ETFs", 85.40, 0.085, "Exposición a empresas de gran y mediana capitalización en países desarrollados. Diversificación global instantánea.", generateHistory(85.40, 0.085, 0.04), "EUNL.DE"),
    Asset("vwce", "Vanguard FTSE All-World ETF", "VWCE", "global", "ETFs", 112.30, 0.088, "Inversión que cubre tanto mercados desarrollados como emergentes en un solo ETF global altamente diversificado.", generateHistory(112.30, 0.088, 0.04), "VWCE.DE"),
    Asset("eimi", "MSCI Emerging Markets ETF", "EIMI", "global", "ETFs", 30.50, 0.072, "Exposición diversificada en las economías emergentes de mayor crecimiento (China, India, Brasil, etc.).", generateHistory(30.50, 0.072, 0.055), "EIMI.L"),
    Asset("eur", "MSCI Europe ETF", "IEUR", "global", "ETFs", 54.20, 0.065, "ETF enfocado en la renta variable de los mercados europeos más desarrollados.", generateHistory(54.20, 0.065, 0.045), "IEUR"),
    Asset("jpn", "MSCI Japan ETF", "EWJ", "global", "ETFs", 68.80, 0.058, "Exposición diversificada en empresas líderes de la economía de Japón.", generateHistory(68.80, 0.058, 0.042), "EWJ"),
    Asset("can", "MSCI Canada ETF", "EWC", "global", "ETFs", 39.50, 0.060, "Acceso a las mayores corporaciones canadienses del sector financiero y energético.", generateHistory(39.50, 0.060, 0.045), "EWC"),
    Asset("pac", "MSCI Pacific ETF", "EPP", "global", "ETFs", 42.10, 0.055, "Exposición a los mercados de la región del Pacífico (Australia, Hong Kong, Singapur).", generateHistory(42.10, 0.055, 0.046), "EPP"),
    Asset("ind", "MSCI India ETF", "INDA", "global", "ETFs", 52.40, 0.110, "Inversión concentrada en el mercado en desarrollo de mayor crecimiento de Asia del Sur.", generateHistory(52.40, 0.110, 0.075), "INDA"),
    Asset("asml", "ASML Holding N.V.", "ASML", "global", "Acciones", 890.50, 0.220, "Monopolio mundial en la fabricación de máquinas litográficas EUV para chips semiconductores avanzados.", generateHistory(890.50, 0.220, 0.085), "ASML"),
    Asset("lvmh", "LVMH Moët Hennessy", "MC", "global", "Acciones", 780.00, 0.135, "Líder global en la industria de lujo de alta gama, poseedor de marcas como Louis Vuitton y Dior.", generateHistory(780.00, 0.135, 0.065), "MC.PA"),
    Asset("sap", "SAP SE", "SAP", "global", "Acciones", 175.20, 0.125, "Líder europeo en software empresarial y planificación de recursos (ERP).", generateHistory(175.20, 0.125, 0.055), "SAP.DE"),
    Asset("tsmc", "TSMC Ltd. ADR", "TSM", "global", "Acciones", 145.40, 0.240, "La fundición de semiconductores por contrato más grande y avanzada del mundo en Taiwán.", generateHistory(145.40, 0.240, 0.090), "TSM"),
    Asset("toyota", "Toyota Motor Corp.", "TM", "global", "Acciones", 230.10, 0.080, "Líder global en fabricación automotriz y desarrollo de vehículos híbridos eficientes.", generateHistory(230.10, 0.080, 0.050), "TM"),
    Asset("nestle", "Nestlé S.A.", "NESN", "global", "Acciones", 92.40, 0.065, "El grupo de alimentación y bebidas más grande del mundo, con sede en Suiza.", generateHistory(92.40, 0.065, 0.035), "NESN.SW"),
    Asset("novartis", "Novartis AG", "NOVN", "global", "Acciones", 88.50, 0.070, "Gigante farmacéutico suizo enfocado en el desarrollo de medicamentos innovadores.", generateHistory(88.50, 0.070, 0.038), "NOVN.SW"),
    Asset("roche", "Roche Holding AG", "ROG", "global", "Acciones", 225.00, 0.060, "Líder global en biotecnología farmacéutica y diagnósticos médicos de precisión.", generateHistory(225.00, 0.060, 0.040), "ROG.SW"),
    Asset("astra", "AstraZeneca PLC", "AZN", "global", "Acciones", 112.50, 0.085, "Compañía biofarmacéutica anglosueca líder en oncología y enfermedades raras.", generateHistory(112.50, 0.085, 0.048), "AZN.L"),
    Asset("shell", "Shell PLC", "SHEL", "global", "Acciones", 31.40, 0.075, "Multinacional energética británica con operaciones globales de gas y petróleo.", generateHistory(31.40, 0.075, 0.052), "SHEL.L"),
    Asset("total", "TotalEnergies SE", "TTE", "global", "Acciones", 65.20, 0.078, "Compañía energética integrada global con creciente inversión en renovables.", generateHistory(65.20, 0.078, 0.050), "TTE.PA"),
    Asset("hsbc", "HSBC Holdings PLC", "HSBA", "global", "Acciones", 6.80, 0.062, "Uno de los mayores grupos de banca y servicios financieros del mundo.", generateHistory(6.80, 0.062, 0.042), "HSBA.L"),
    Asset("siemens", "Siemens AG", "SIE", "global", "Acciones", 168.40, 0.110, "Conglomerado industrial alemán enfocado en digitalización, automatización e infraestructura.", generateHistory(168.40, 0.110, 0.058), "SIE.DE"),
    Asset("allianz", "Allianz SE", "ALV", "global", "Acciones", 245.50, 0.090, "Líder europeo en servicios financieros y seguros de vida y propiedad.", generateHistory(245.50, 0.090, 0.045), "ALV.DE"),
    Asset("inditex", "Inditex S.A.", "ITX", "global", "Acciones", 44.20, 0.105, "Líder global en distribución de moda rápida (Zara, Massimo Dutti, etc.).", generateHistory(44.20, 0.105, 0.055), "ITX.MC"),
    Asset("iberdrola", "Iberdrola S.A.", "IBE", "global", "Acciones", 11.80, 0.085, "Líder global en energía eólica y redes eléctricas inteligentes.", generateHistory(11.80, 0.085, 0.040), "IBE.MC"),
    Asset("santander", "Banco Santander S.A.", "SAN", "global", "Acciones", 4.50, 0.070, "Grupo bancario español con fuerte presencia minorista en Europa y América.", generateHistory(4.50, 0.070, 0.060), "SAN.MC"),
    Asset("bbva", "BBVA S.A.", "BBVA", "global", "Acciones", 9.80, 0.085, "Institución financiera española líder en banca digital y mercados emergentes.", generateHistory(9.80, 0.085, 0.065), "BBVA.MC"),

    // RENTA VARIABLE EE. UU. (37 activos)
    Asset("apple", "Apple Inc.", "AAPL", "us", "Acciones", 175.50, 0.180, "Empresa tecnológica multinacional líder en hardware, software y servicios móviles premium.", generateHistory(175.50, 0.180, 0.08), "AAPL"),
    Asset("microsoft", "Microsoft Corp.", "MSFT", "us", "Acciones", 420.20, 0.165, "Líder mundial en software, servicios en la nube (Azure), IA y computación personal.", generateHistory(420.20, 0.165, 0.065), "MSFT"),
    Asset("nvidia", "Nvidia Corp.", "NVDA", "us", "Acciones", 875.00, 0.320, "Líder indiscutible en semiconductores para inteligencia artificial y chips gráficos de alto rendimiento.", generateHistory(875.00, 0.320, 0.120), "NVDA"),
    Asset("google", "Alphabet Inc.", "GOOGL", "us", "Acciones", 152.40, 0.150, "Holding multinacional de Google. Dominio absoluto en búsquedas web, publicidad e infraestructura de IA.", generateHistory(152.40, 0.150, 0.062), "GOOGL"),
    Asset("amazon", "Amazon.com Inc.", "AMZN", "us", "Acciones", 178.20, 0.160, "Líder mundial en comercio electrónico y computación en la nube a través de AWS.", generateHistory(178.20, 0.160, 0.068), "AMZN"),
    Asset("meta", "Meta Platforms Inc.", "META", "us", "Acciones", 495.50, 0.220, "Dueña de las principales redes sociales mundiales (Facebook, Instagram, WhatsApp) y líder en IA de código abierto.", generateHistory(495.50, 0.220, 0.082), "META"),
    Asset("tesla", "Tesla Inc.", "TSLA", "us", "Acciones", 170.10, 0.220, "Pionera global en vehículos eléctricos, almacenamiento de energía limpia y tecnologías autónomas.", generateHistory(170.10, 0.220, 0.11), "TSLA"),
    Asset("berkshire", "Berkshire Hathaway", "BRK.B", "us", "Acciones", 405.20, 0.095, "Holding de inversión diversificado gestionado por Warren Buffett.", generateHistory(405.20, 0.095, 0.038), "BRK-B"),
    Asset("lilly", "Eli Lilly & Co.", "LLY", "us", "Acciones", 760.40, 0.240, "Compañía farmacéutica global líder en tratamientos para la diabetes y obesidad de alta demanda.", generateHistory(760.40, 0.240, 0.080), "LLY"),
    Asset("broadcom", "Broadcom Inc.", "AVGO", "us", "Acciones", 1320.00, 0.200, "Gigante de semiconductores inalámbricos, de infraestructura y soluciones de software empresarial.", generateHistory(1320.00, 0.200, 0.075), "AVGO"),
    Asset("jpmorgan", "JPMorgan Chase & Co.", "JPM", "us", "Acciones", 195.50, 0.110, "El banco comercial y de inversión más grande de Estados Unidos y líder financiero global.", generateHistory(195.50, 0.110, 0.048), "JPM"),
    Asset("unitedhealth", "UnitedHealth Group", "UNH", "us", "Acciones", 480.20, 0.105, "La mayor empresa privada de seguros médicos y servicios sanitarios de EE.UU.", generateHistory(480.20, 0.105, 0.042), "UNH"),
    Asset("visa", "Visa Inc.", "V", "us", "Acciones", 275.50, 0.125, "Líder global en procesamiento de pagos digitales y redes financieras globales.", generateHistory(275.50, 0.125, 0.045), "V"),
    Asset("mastercard", "Mastercard Inc.", "MA", "us", "Acciones", 465.20, 0.130, "Segunda red de procesamiento de pagos más grande del mundo con altas barreras de entrada.", generateHistory(465.20, 0.130, 0.048), "MA"),
    Asset("jnj", "Johnson & Johnson", "JNJ", "us", "Acciones", 158.40, 0.070, "Multinacional diversificada de productos médicos, farmacéuticos y de salud familiar.", generateHistory(158.40, 0.070, 0.035), "JNJ"),
    Asset("exxon", "Exxon Mobil Corp.", "XOM", "us", "Acciones", 118.20, 0.085, "Una de las compañías energéticas de petróleo y gas más grandes del mundo.", generateHistory(118.20, 0.085, 0.052), "XOM"),
    Asset("walmart", "Walmart Inc.", "WMT", "us", "Acciones", 60.50, 0.080, "Líder mundial de supermercados y venta minorista por volumen.", generateHistory(60.50, 0.080, 0.038), "WMT"),
    Asset("procter", "Procter & Gamble", "PG", "us", "Acciones", 160.20, 0.075, "Multinacional líder en bienes de consumo diario de marca (Gillette, Pampers, Oral-B).", generateHistory(160.20, 0.075, 0.030), "PG"),
    Asset("homedepot", "Home Depot Inc.", "HD", "us", "Acciones", 375.40, 0.105, "La mayor cadena de tiendas de mejoras para el hogar y bricolaje del mundo.", generateHistory(375.40, 0.105, 0.046), "HD"),
    Asset("chevron", "Chevron Corp.", "CVX", "us", "Acciones", 158.20, 0.080, "Corporación petrolera multinacional integrada con gran flujo de caja y dividendos.", generateHistory(158.20, 0.080, 0.054), "CVX"),
    Asset("merck", "Merck & Co. Inc.", "MRK", "us", "Acciones", 125.40, 0.085, "Compañía farmacéutica global enfocada en tratamientos de oncología y vacunas.", generateHistory(125.40, 0.085, 0.040), "MRK"),
    Asset("costco", "Costco Wholesale", "COST", "us", "Acciones", 725.50, 0.145, "Cadena de tiendas de autoservicio en formato club con membresía global y alta retención.", generateHistory(725.50, 0.145, 0.052), "COST"),
    Asset("amd", "Advanced Micro Devices", "AMD", "us", "Acciones", 180.20, 0.200, "Líder de procesadores y tarjetas gráficas para ordenadores, consolas y servidores de IA.", generateHistory(180.20, 0.200, 0.095), "AMD"),
    Asset("netflix", "Netflix Inc.", "NFLX", "us", "Acciones", 610.20, 0.170, "Líder global e innovador indiscutible de streaming de video por suscripción.", generateHistory(610.20, 0.170, 0.078), "NFLX"),
    Asset("salesforce", "Salesforce Inc.", "CRM", "us", "Acciones", 295.50, 0.130, "Líder absoluto de software de gestión de relaciones con clientes (CRM) en la nube.", generateHistory(295.50, 0.130, 0.060), "CRM"),
    Asset("cocacola", "Coca-Cola Co.", "KO", "us", "Acciones", 60.10, 0.070, "La mayor compañía de bebidas no alcohólicas del mundo con una marca icónica de bajo riesgo.", generateHistory(60.10, 0.070, 0.032), "KO"),
    Asset("pepsico", "PepsiCo Inc.", "PEP", "us", "Acciones", 168.40, 0.075, "Multinacional de bebidas y snacks diversificada (Lays, Quaker, Doritos).", generateHistory(168.40, 0.075, 0.035), "PEP"),
    Asset("adobe", "Adobe Inc.", "ADBE", "us", "Acciones", 520.40, 0.140, "Monopolio en software creative de diseño gráfico, video y documentos digitales.", generateHistory(520.40, 0.140, 0.068), "ADBE"),
    Asset("disney", "The Walt Disney Co.", "DIS", "us", "Acciones", 115.50, 0.090, "Gigante de entretenimiento global, parques temáticos y catálogo mediático clásico.", generateHistory(115.50, 0.090, 0.062), "DIS"),
    Asset("nike", "Nike Inc.", "NKE", "us", "Acciones", 100.20, 0.095, "La marca y fabricante líder mundial de calzado, indumentaria y equipamiento deportivo.", generateHistory(100.20, 0.095, 0.056), "NKE"),
    Asset("mcdonalds", "McDonald's Corp.", "MCD", "us", "Acciones", 285.50, 0.085, "El grupo de restauración de comida rápida más grande y valioso a nivel inmobiliario.", generateHistory(285.50, 0.085, 0.038), "MCD"),
    Asset("intel", "Intel Corp.", "INTC", "us", "Acciones", 42.40, 0.080, "Líder fabricante de semiconductores y microprocesadores de arquitectura x86.", generateHistory(42.40, 0.080, 0.082), "INTC"),
    Asset("cisco", "Cisco Systems", "CSCO", "us", "Acciones", 48.50, 0.070, "Líder global en equipos de redes, telecomunicaciones e infraestructura de internet.", generateHistory(48.50, 0.070, 0.038), "CSCO"),
    Asset("wellsfargo", "Wells Fargo & Co.", "WFC", "us", "Acciones", 56.40, 0.090, "Una de las cuatro principales corporaciones bancarias y crediticias de EE.UU.", generateHistory(56.40, 0.090, 0.055), "WFC"),
    Asset("qualcomm", "Qualcomm Inc.", "QCOM", "us", "Acciones", 170.50, 0.135, "Líder global en chips para telefonía móvil, patentes 5G y soluciones de conectividad.", generateHistory(170.50, 0.135, 0.065), "QCOM"),
    Asset("verizon", "Verizon Communications", "VZ", "us", "Acciones", 40.20, 0.065, "El principal proveedor de redes y telecomunicaciones móviles en Estados Unidos.", generateHistory(40.20, 0.065, 0.034), "VZ"),
    Asset("pfizer", "Pfizer Inc.", "PFE", "us", "Acciones", 26.50, 0.060, "Compañía biofarmacéutica global enfocada en inmunizaciones, oncología y medicina interna.", generateHistory(26.50, 0.060, 0.045), "PFE"),
    Asset("mstr", "MicroStrategy Incorporated", "MSTR", "us", "Acciones", 1650.0, 0.350, "Compañía de software empresarial conocida por su gran tesorería en Bitcoin.", generateHistory(1650.0, 0.350, 0.20), "MSTR"),
    Asset("pltr", "Palantir Technologies Inc.", "PLTR", "us", "Acciones", 22.40, 0.200, "Compañía especializada en análisis de big data y plataformas de inteligencia artificial.", generateHistory(22.40, 0.200, 0.09), "PLTR"),
    Asset("coin", "Coinbase Global Inc.", "COIN", "us", "Acciones", 240.50, 0.300, "La plataforma de intercambio de criptomonedas más grande y regulada de EE.UU.", generateHistory(240.50, 0.300, 0.18), "COIN"),
    Asset("riot", "Riot Platforms Inc.", "RIOT", "us", "Acciones", 9.80, 0.250, "Empresa dedicada a la minería de Bitcoin y provisión de infraestructura digital.", generateHistory(9.80, 0.250, 0.15), "RIOT"),
    Asset("mara", "MARA Holdings Inc.", "MARA", "us", "Acciones", 18.20, 0.280, "Una de las empresas mineras de Bitcoin más grandes del mundo.", generateHistory(18.20, 0.280, 0.16), "MARA"),
    Asset("sp500", "Índice S&P 500 (SP500)", "SPX", "us", "ETFs", 5100.00, 0.102, "El índice S&P 500 (^GSPC), que agrupa a las 500 mayores empresas cotizadas de EE.UU.", generateHistory(5100.00, 0.102, 0.05), "^GSPC"),
    Asset("nasdaq", "Índice Nasdaq 100 (NDX)", "NDX", "us", "ETFs", 18000.00, 0.145, "El índice Nasdaq 100 (^NDX), que reúne a las 100 mayores empresas no financieras y tecnológicas de EE.UU.", generateHistory(18000.00, 0.145, 0.07), "^NDX"),
    Asset("vix", "Índice de Volatilidad VIX", "VIX", "us", "Derivados", 14.50, -0.05, "Índice de volatilidad de opciones del S&P 500 (VIX), conocido como el índice del miedo.", generateHistory(14.50, -0.05, 0.12), "^VIX"),

    // RENTA FIJA (12 activos)
    Asset("cuenta", "Cuenta Remunerada", "CASH", "fija", "Efectivo", 1.00, 0.030, "Tu dinero en efectivo generando intereses diarios, totalmente líquido y asegurado por FGD.", generateHistory(1.00, 0.030, 0.001), "CASH"),
    Asset("deposito", "Depósito Plazo Fijo", "DEP", "fija", "Efectivo", 1.00, 0.032, "Depósito garantizado a plazo de 1 año con rentabilidad predecible y fija de bajo riesgo.", generateHistory(1.00, 0.032, 0.001), "DEP"),
    Asset("bonos", "Bonos Globales ETF", "EUNA", "fija", "ETFs", 48.30, 0.040, "Bonos gubernamentales y corporativos de alta calidad a nivel global para mitigar caídas de mercado.", generateHistory(48.30, 0.040, 0.020), "EUNA.DE"),
    Asset("treasuries", "US Treasuries 1-3 Yr ETF", "IBTS", "fija", "ETFs", 95.80, 0.035, "Bonos de deuda soberana de Estados Unidos a corto plazo. Máxima seguridad de cobro.", generateHistory(95.80, 0.035, 0.015), "IBTS.L"),
    Asset("treasuries_med", "US Treasuries 7-10 Yr", "IEF", "fija", "ETFs", 92.50, 0.042, "Bonos de la tesorería de EE.UU. a mediano plazo para diversificar riesgos macroeconómicos.", generateHistory(92.50, 0.042, 0.028), "IEF"),
    Asset("treasuries_long", "US Treasuries 20+ Yr", "TLT", "fija", "ETFs", 88.40, 0.050, "Exposición a bonos del tesoro de EE.UU. con vencimiento a largo plazo (20+ años).", generateHistory(88.40, 0.050, 0.042), "TLT"),
    Asset("euro_gov", "Euro Govt Bond ETF", "VETY", "fija", "ETFs", 205.40, 0.032, "Cesta diversificada de bonos gubernamentales denominados en euros de países AAA.", generateHistory(205.40, 0.032, 0.022), "VETY.DE"),
    Asset("euro_corp", "Euro Corp Bond ETF", "VECP", "fija", "ETFs", 45.20, 0.038, "Bonos corporativos de grado de inversión emitidos por empresas líderes de la Eurozona.", generateHistory(45.20, 0.038, 0.018), "VECP.DE"),
    Asset("high_yield", "High Yield Corp Bond ETF", "HYG", "fija", "ETFs", 75.60, 0.065, "Bonos corporativos de alto rendimiento y mayor riesgo relativo de EE.UU.", generateHistory(75.60, 0.065, 0.038), "HYG"),
    Asset("tips", "Inflation-Protected Bonds", "TIP", "fija", "ETFs", 102.50, 0.035, "Bonos del tesoro estadounidense indexados a la inflación para preservar poder de compra.", generateHistory(102.50, 0.035, 0.020), "TIP"),
    Asset("muni", "Municipal Bond ETF", "MUB", "fija", "ETFs", 105.80, 0.030, "Bonos emitidos por gobiernos locales de EE.UU., típicamente libres de impuestos federales.", generateHistory(105.80, 0.030, 0.016), "MUB"),
    Asset("short_corp", "US Short-Term Corporate", "VCSH", "fija", "ETFs", 78.40, 0.040, "Bonos corporativos a corto plazo (1 a 5 años) de alta liquidez y bajo riesgo.", generateHistory(78.40, 0.040, 0.012), "VCSH"),
    Asset("eurusd", "Euro / Dólar US (EUR/USD)", "EURUSD", "fija", "Efectivo", 1.08, 0.0, "Tipo de cambio Euro frente al Dólar Estadounidense (EUR/USD, EURUSD=X).", generateHistory(1.08, 0.0, 0.01), "EURUSD=X"),

    // METALES Y MATERIAS PRIMAS (14 activos)
    Asset("oro", "Oro Físico (XAU/USD)", "GOLD (XAUUSD)", "metales", "Derivados", 2400.00, 0.055, "Precio del Oro Spot por onza en USD (XAU/USD). Activo refugio histórico contra inflación.", generateHistory(2400.00, 0.055, 0.050), "GC=F"),
    Asset("plata", "Plata Física (XAG/USD)", "SILVER (XAGUSD)", "metales", "Derivados", 28.50, 0.060, "Precio de la Plata Spot por onza en USD (XAG/USD). Metal precioso con uso industrial y de reserva.", generateHistory(28.50, 0.060, 0.070), "SI=F"),
    Asset("mineras", "Gold Miners ETF", "GDX", "metales", "ETFs", 31.20, 0.048, "ETF diversificado en las principales compañías de minería y extracción de oro mundiales.", generateHistory(31.20, 0.048, 0.080), "GDX"),
    Asset("platino", "Platino Spot (XPT/USD)", "PL=F (XPTUSD)", "metales", "Derivados", 920.00, 0.050, "Contratos de futuros de platino físico, metal precioso e industrial de tierras raras (XPTUSD).", generateHistory(920.00, 0.050, 0.075), "PL=F"),
    Asset("paladio", "Paladio Spot (XPD/USD)", "PA=F (XPDUSD)", "metales", "Derivados", 980.00, 0.045, "Metal noble utilizado masivamente en catalizadores industriales y sistemas de escape (XPDUSD).", generateHistory(980.00, 0.045, 0.090), "PA=F"),
    Asset("cobre", "Cobre Spot (COPPER)", "HG=F", "metales", "Derivados", 4.10, 0.058, "Metal industrial clave para la electrificación mundial (Cobre / COPPER).", generateHistory(4.10, 0.058, 0.065), "HG=F"),
    Asset("brent", "Petróleo Brent (OIL/USD)", "BZ=F (USOIL)", "metales", "Derivados", 82.50, 0.060, "Referencia internacional del mercado petrolero crudo del Mar del Norte (Brent / USOIL / Crude Oil).", generateHistory(82.50, 0.060, 0.095), "BZ=F"),
    Asset("wti", "Petróleo WTI (OIL/USD)", "CL=F (USOIL)", "metales", "Derivados", 78.40, 0.058, "Futuros de crudo de referencia de West Texas Intermediate de EE.UU. (WTI / USOIL / Crude Oil).", generateHistory(78.40, 0.058, 0.098), "CL=F"),
    Asset("gas", "Gas Natural Spot", "NG=F", "metales", "Derivados", 1.85, 0.040, "Materia prima energética muy volátil e indispensable para la generación eléctrica global.", generateHistory(1.85, 0.040, 0.150), "NG=F"),
    Asset("silver_miners", "Silver Miners ETF", "SIL", "metales", "ETFs", 28.50, 0.055, "Exposición a empresas globales especializadas en minería y refinado de plata.", generateHistory(28.50, 0.055, 0.092), "SIL"),
    Asset("commodities", "Invesco Commodities Index", "PDBC", "metales", "ETFs", 14.20, 0.045, "Cesta diversificada en materias primas (metales, energía, agricultura) en un solo ETF.", generateHistory(14.20, 0.045, 0.055), "PDBC"),
    Asset("agri", "Agriculture Fund ETF", "DBA", "metales", "ETFs", 24.80, 0.040, "ETF que sigue los futuros de productos agrícolas básicos (granos, azúcar, café).", generateHistory(24.80, 0.040, 0.048), "DBA"),
    Asset("steel", "Steel Index ETF", "SLX", "metales", "ETFs", 68.20, 0.065, "ETF diversificado en las mayores siderúrgicas y empresas productoras de acero.", generateHistory(68.20, 0.065, 0.078), "SLX"),
    Asset("copper_miners", "Global Copper Miners", "COPX", "metales", "ETFs", 42.40, 0.090, "Inversión diversificada en compañías globales dedicadas a la extracción de cobre.", generateHistory(42.40, 0.090, 0.082), "COPX"),
    Asset("dxy", "Índice Dólar (DXY)", "DXY", "metales", "Derivados", 104.50, 0.0, "Índice que mide el valor del dólar estadounidense con relación a una cesta de monedas extranjeras (DXY / DX-Y.NYB).", generateHistory(104.50, 0.0, 0.015), "DX-Y.NYB"),

    // CRIPTO (46 activos)
    Asset("btc", "Bitcoin", "BTC", "cripto", "Cripto", 62000.0, 0.450, "Oro digital descentralizado. Activo muy volátil pero con alto potencial asimétrico a largo plazo.", generateHistory(62000.0, 0.450, 0.150), "BTC-USD"),
    Asset("eth", "Ethereum", "ETH", "cripto", "Cripto", 3100.0, 0.500, "Plataforma líder mundial de contratos inteligentes y finanzas descentralizadas (DeFi).", generateHistory(3100.0, 0.500, 0.180), "ETH-USD"),
    Asset("bnb", "BNB", "BNB", "cripto", "Cripto", 580.00, 0.400, "Moneda de utilidad nativa del ecosistema del exchange global Binance.", generateHistory(580.00, 0.400, 0.160), "BNB-USD"),
    Asset("sol", "Solana", "SOL", "cripto", "Cripto", 150.00, 0.650, "Blockchain de capa 1 de velocidad ultra-rápida y bajas comisiones. Fuerte ecosistema Web3.", generateHistory(150.00, 0.650, 0.220), "SOL-USD"),
    Asset("xrp", "Ripple", "XRP", "cripto", "Cripto", 0.52, 0.220, "Protocolo cripto de liquidación de pagos y transferencias transfronterizas rápidas.", generateHistory(0.52, 0.220, 0.140), "XRP-USD"),
    Asset("ada", "Cardano", "ADA", "cripto", "Cripto", 0.50, 0.350, "Plataforma blockchain enfocada en la seguridad institucional, escalabilidad y verificación formal.", generateHistory(0.50, 0.350, 0.190), "ADA-USD"),
    Asset("doge", "Dogecoin", "DOGE", "cripto", "Cripto", 0.14, 0.550, "La primera y más popular moneda de meme de internet basada en la comunidad y soporte social.", generateHistory(0.14, 0.550, 0.280), "DOGE-USD"),
    Asset("shib", "Shiba Inu", "SHIB", "cripto", "Cripto", 0.000022, 0.600, "Token ERC-20 descentralizado de gran popularidad con su propio exchange ShibaSwap.", generateHistory(0.000022, 0.600, 0.320), "SHIB-USD"),
    Asset("dot", "Polkadot", "DOT", "cripto", "Cripto", 6.80, 0.320, "Protocolo de red multicadena que conecta blockchains permitiendo transferir datos entre ellas.", generateHistory(6.80, 0.320, 0.160), "DOT-USD"),
    Asset("avax", "Avalanche", "AVAX", "cripto", "Cripto", 36.40, 0.450, "Capa 1 diseñada para transacciones rápidas y subredes personalizadas empresariales.", generateHistory(36.40, 0.450, 0.190), "AVAX-USD"),
    Asset("link", "Chainlink", "LINK", "cripto", "Cripto", 14.50, 0.300, "Red de oráculos descentralizada que conecta contratos inteligentes con datos reales del exterior.", generateHistory(14.50, 0.300, 0.140), "LINK-USD"),
    Asset("matic", "Polygon", "MATIC", "cripto", "Cripto", 0.68, 0.280, "Solución de escalabilidad de capa 2 para Ethereum, permitiendo transacciones baratas.", generateHistory(0.68, 0.280, 0.150), "MATIC-USD"),
    Asset("uni", "Uniswap", "UNI", "cripto", "Cripto", 7.50, 0.300, "Token de gobernanza del protocolo descentralizado de intercambio automático líder en Ethereum.", generateHistory(7.50, 0.300, 0.170), "UNI-USD"),
    Asset("ltc", "Litecoin", "LTC", "cripto", "Cripto", 78.40, 0.200, "Histórica red de pagos global y rápida creada como la plata digital hermana de Bitcoin.", generateHistory(78.40, 0.200, 0.130), "LTC-USD"),
    Asset("near", "NEAR Protocol", "NEAR", "cripto", "Cripto", 5.80, 0.500, "Blockchain de capa 1 diseñada para facilidad de uso y alta escalabilidad mediante sharding.", generateHistory(5.80, 0.500, 0.200), "NEAR-USD"),
    Asset("atom", "Cosmos", "ATOM", "cripto", "Cripto", 8.40, 0.220, "Ecosistema interconectable de blockchains soberanas gracias al protocolo IBC.", generateHistory(8.40, 0.220, 0.140), "ATOM-USD"),
    Asset("xlm", "Stellar", "XLM", "cripto", "Cripto", 0.11, 0.180, "Red descentralizada diseñada para transferencias rápidas y de muy bajo costo de divisas.", generateHistory(0.11, 0.180, 0.130), "XLM-USD"),
    Asset("icp", "Internet Computer", "ICP", "cripto", "Cripto", 11.20, 0.400, "Proyecto ambicioso que extiende el internet para alojar software y servicios directo en blockchain.", generateHistory(11.20, 0.400, 0.210), "ICP-USD"),
    Asset("pepe", "Pepe", "PEPE", "cripto", "Cripto", 0.000008, 0.900, "Memecoin hiper-volátil inspirada en el famoso meme de Pepe the Frog.", generateHistory(0.000008, 0.900, 0.450), "PEPE-USD"),
    Asset("render", "Render", "RENDER", "cripto", "Cripto", 7.80, 0.650, "Red descentralizada de computación por GPU para renderizado 3D e inteligencia artificial.", generateHistory(7.80, 0.650, 0.240), "RENDER-USD"),
    Asset("tia", "Celestia", "TIA", "cripto", "Cripto", 9.20, 0.600, "La primera red modular de disponibilidad de datos para escalar fácilmente rollups.", generateHistory(9.20, 0.600, 0.250), "TIA-USD"),
    Asset("inj", "Injective", "INJ", "cripto", "Cripto", 24.50, 0.550, "Capa 1 optimizada exclusivamente para construir aplicaciones financieras DeFi de alta velocidad.", generateHistory(24.50, 0.550, 0.210), "INJ-USD"),
    Asset("fet", "Fetch.ai", "FET", "cripto", "Cripto", 2.10, 0.600, "Red descentralizada de agentes autónomos y computación inteligente con IA.", generateHistory(2.10, 0.600, 0.260), "FET-USD"),
    Asset("sui", "Sui", "SUI", "cripto", "Cripto", 1.05, 0.550, "Capa 1 construida en lenguaje Move con alta velocidad paralela y modelado centrado en objetos.", generateHistory(1.05, 0.550, 0.220), "SUI-USD"),
    Asset("apt", "Aptos", "APT", "cripto", "Cripto", 8.20, 0.500, "Blockchain de capa 1 creada por exingenieros de Meta enfocada en escalabilidad y Move.", generateHistory(8.20, 0.500, 0.210), "APT-USD"),
    Asset("arb", "Arbitrum", "ARB", "cripto", "Cripto", 0.95, 0.400, "Solución líder de escalabilidad de Capa 2 (Optimistic Rollup) para Ethereum.", generateHistory(0.95, 0.400, 0.180), "ARB-USD"),
    Asset("op", "Optimism", "OP", "cripto", "Cripto", 2.40, 0.420, "Capa 2 centrada en la descentralización comunitaria y gobernanza por la Superchain.", generateHistory(2.40, 0.420, 0.190), "OP-USD"),
    Asset("aave", "Aave", "AAVE", "cripto", "Cripto", 85.00, 0.350, "Protocolo líder indiscutible del mercado monetario y préstamos descentralizados.", generateHistory(85.00, 0.350, 0.170), "AAVE-USD"),
    Asset("ftm", "Fantom", "FTM", "cripto", "Cripto", 0.72, 0.480, "Plataforma de contratos inteligentes altamente escalable basada en tecnología DAG.", generateHistory(0.72, 0.480, 0.230), "FTM-USD"),
    Asset("rune", "THORChain", "RUNE", "cripto", "Cripto", 5.20, 0.520, "Protocolo de liquidez cross-chain que permite intercambiar criptos nativas directamente.", generateHistory(5.20, 0.520, 0.240), "RUNE-USD"),
    Asset("stx", "Stacks", "STX", "cripto", "Cripto", 1.95, 0.420, "Capa inteligente para Bitcoin que introduce contratos inteligentes y dApps nativas.", generateHistory(1.95, 0.420, 0.200), "STX-USD"),
    Asset("hbar", "Hedera", "HBAR", "cripto", "Cripto", 0.08, 0.250, "Red pública de gobernanza institucional basada en Hashgraph para transacciones rápidas.", generateHistory(0.08, 0.250, 0.150), "HBAR-USD"),
    Asset("fil", "Filecoin", "FIL", "cripto", "Cripto", 5.40, 0.300, "Red global descentralizada de almacenamiento e incentivos de datos.", generateHistory(5.40, 0.300, 0.180), "FIL-USD"),
    Asset("cro", "Cronos", "CRO", "cripto", "Cripto", 0.12, 0.280, "Blockchain compatible con EVM construida para impulsar el exchange Crypto.com.", generateHistory(0.12, 0.280, 0.160), "CRO-USD"),
    Asset("imx", "Immutable", "IMX", "cripto", "Cripto", 1.85, 0.500, "Solución de Capa 2 para Ethereum enfocada en el gaming Web3 y transacciones NFT rápidas.", generateHistory(1.85, 0.500, 0.210), "IMX-USD"),
    Asset("mkr", "Maker", "MKR", "cripto", "Cripto", 2800.0, 0.300, "Gobernanza del sistema de préstamos de la stablecoin descentralizada DAI.", generateHistory(2800.0, 0.300, 0.150), "MKR-USD"),
    Asset("kas", "Kaspa", "KAS", "cripto", "Cripto", 0.14, 0.650, "Criptomoneda de prueba de trabajo basada en un protocolo BlockDAG de velocidad ultrarápida.", generateHistory(0.14, 0.650, 0.240), "KAS-USD"),
    Asset("ldo", "Lido DAO", "LDO", "cripto", "Cripto", 1.90, 0.380, "Token del protocolo líder de staking líquido de Ethereum (stETH).", generateHistory(1.90, 0.380, 0.180), "LDO-USD"),
    Asset("grt", "The Graph", "GRT", "cripto", "Cripto", 0.24, 0.350, "Protocolo de indexación descentralizado para consultar datos eficientemente de blockchains.", generateHistory(0.24, 0.350, 0.160), "GRT-USD"),
    Asset("jup", "Jupiter", "JUP", "cripto", "Cripto", 1.02, 0.580, "El principal agregador de liquidez e intercambio descentralizado en la red Solana.", generateHistory(1.02, 0.580, 0.230), "JUP-USD"),
    Asset("pyth", "Pyth Network", "PYTH", "cripto", "Cripto", 0.55, 0.450, "Red de oráculos financieros en tiempo real de baja latencia especializada en dApps.", generateHistory(0.55, 0.450, 0.200), "PYTH-USD"),
    Asset("bonk", "Bonk", "BONK", "cripto", "Cripto", 0.000021, 0.850, "La principal moneda social de meme comunitaria del ecosistema Solana.", generateHistory(0.000021, 0.850, 0.380), "BONK-USD"),
    Asset("wif", "dogwifhat", "WIF", "cripto", "Cripto", 2.80, 0.880, "Memecoin popular de Solana que representa a un perro con un gorro tejido.", generateHistory(2.80, 0.880, 0.420), "WIF-USD"),
    Asset("floki", "Floki", "FLOKI", "cripto", "Cripto", 0.00018, 0.800, "Proyecto memecoin multifacético con utilidades Web3, DeFi y metaverso.", generateHistory(0.00018, 0.800, 0.350), "FLOKI-USD"),
    Asset("jasmy", "JasmyCoin", "JASMY", "cripto", "Cripto", 0.018, 0.420, "Proyecto enfocado en la democratización y seguridad de datos del Internet de las Cosas (IoT).", generateHistory(0.018, 0.420, 0.280), "JASMY-USD"),
    Asset("ar", "Arweave", "AR", "cripto", "Cripto", 32.50, 0.500, "Protocolo de almacenamiento web permanente y resistente a la censura global.", generateHistory(32.50, 0.500, 0.220), "AR-USD")
)

val QUESTIONS = listOf(
    RiskQuestion(1, "¿En qué rango de edad estás?", listOf(
        RiskOption("18–30 (Más margen temporal)", 4),
        RiskOption("31–45 (En pleno crecimiento)", 3),
        RiskOption("46–60 (Acercándote a metas)", 2),
        RiskOption("+60 (Cerca o en la jubilación)", 1)
    )),
    RiskQuestion(2, "¿Cuánto tiempo vas a mantener invertido este dinero?", listOf(
        RiskOption("< 3 años (Corto plazo)", 1),
        RiskOption("3–7 años (Medio plazo)", 2),
        RiskOption("7–15 años (Largo plazo)", 3),
        RiskOption("+15 años (Muy largo plazo)", 4)
    )),
    RiskQuestion(3, "¿Tienes un fondo de emergencia (3–6 meses de gastos) aparte de lo que vas a invertir?", listOf(
        RiskOption("No, voy justo (Sin colchón)", 1),
        RiskOption("No, pero cubriría un imprevisto (Parcial)", 2),
        RiskOption("Sí, ~3 meses (Cubierto)", 3),
        RiskOption("Sí, 6+ meses (Bien cubierto)", 4)
    )),
    RiskQuestion(4, "¿Cómo de estables y previsibles son tus ingresos?", listOf(
        RiskOption("Muy inestables (Irregulares)", 1),
        RiskOption("Algo variables (Variables)", 2),
        RiskOption("Estables (Previsibles)", 3),
        RiskOption("Muy estables y al alza (Sólidos)", 4)
    )),
    RiskQuestion(5, "¿Qué parte de tu patrimonio financiero vas a invertir aquí?", listOf(
        RiskOption("Casi todo (>75%) (La mayoría)", 4),
        RiskOption("Grande (50–75%) (Una parte importante)", 3),
        RiskOption("Moderada (25–50%) (Una parte media)", 2),
        RiskOption("Pequeña (<25%) (Una parte pequeña)", 1)
    )),
    RiskQuestion(6, "¿Tienes deudas o compromisos relevantes (al margen de la hipoteca)?", listOf(
        RiskOption("Sí, deudas elevadas (Apalancado)", 1),
        RiskOption("Algunas deudas moderadas (Manejables)", 2),
        RiskOption("Solo hipoteca asumible (Controladas)", 3),
        RiskOption("Ninguna (Sin deudas)", 4)
    )),
    RiskQuestion(7, "Tu cartera cae un 20% en pocos meses. ¿Qué haces?", listOf(
        RiskOption("Vendo para no perder más (Me agobia)", 1),
        RiskOption("Vendo una parte (Reduzco riesgo)", 2),
        RiskOption("Aguanto el plan (Mantengo)", 3),
        RiskOption("Compro más (Es una oportunidad)", 4)
    )),
    RiskQuestion(8, "¿Con qué cartera estarías más cómodo en un año (mejor / peor escenario)?", listOf(
        RiskOption("+3% / 0% (Sin sustos)", 1),
        RiskOption("+8% / −8% (Oscilación leve)", 2),
        RiskOption("+15% / −18% (Oscilación media)", 3),
        RiskOption("+25% / −30% (Oscilación alta)", 4)
    )),
    RiskQuestion(9, "¿Cómo te describirían tus allegados ante el dinero y el riesgo?", listOf(
        RiskOption("Muy prudente (Conservador)", 1),
        RiskOption("Cauto pero abierto (Moderado)", 2),
        RiskOption("Arriesgo tras informarme (Decidido)", 3),
        RiskOption("Me gusta arriesgar (Audaz)", 4)
    )),
    RiskQuestion(10, "Cuando piensas en \"riesgo\" financiero, ¿qué te viene antes a la mente?", listOf(
        RiskOption("Pérdida (Peligro)", 1),
        RiskOption("Incertidumbre (Duda)", 2),
        RiskOption("Oportunidad (Posibilidad)", 3),
        RiskOption("Emoción (Reto)", 4)
    )),
    RiskQuestion(11, "Si tus inversiones cayeran con fuerza, ¿cómo lo vivirías?", listOf(
        RiskOption("Me quitaría el sueño (Mucha ansiedad)", 1),
        RiskOption("Me preocuparía bastante (Inquietud)", 2),
        RiskOption("Con calma (Tranquilo)", 3),
        RiskOption("Parte normal del proceso (Indiferente)", 4)
    )),
    RiskQuestion(12, "¿Qué experiencia tienes invirtiendo?", listOf(
        RiskOption("Ninguna (Empiezo ahora)", 1),
        RiskOption("Algo (depósitos / algún fondo) (Básica)", 2),
        RiskOption("ETFs / acciones hace años (Media)", 3),
        RiskOption("Activa, incl. volátiles (Alta)", 4)
    )),
    RiskQuestion(13, "¿Con qué productos te sientes familiarizado?", listOf(
        RiskOption("Ninguno — Solo sencillos", 1),
        RiskOption("Depósitos / fondos", 2),
        RiskOption("ETFs y renta fija (Indexado)", 3),
        RiskOption("Todos, incl. cripto y volatilidad (Avanzado)", 4)
    )),
    RiskQuestion(14, "¿Cuál es tu objetivo principal con este dinero?", listOf(
        RiskOption("Preservarlo (Que no pierda valor)", 1),
        RiskOption("Batir a la inflación (Mantener poder adquisitivo)", 2),
        RiskOption("Crecer a largo plazo (Hacerlo crecer)", 3),
        RiskOption("Maximizar rentabilidad (Máximo crecimiento)", 4)
    )),
    RiskQuestion(15, "¿Es probable que necesites retirar este dinero de forma imprevista?", listOf(
        RiskOption("Sí, probable (Lo necesitaré)", 1),
        RiskOption("Quizá una parte (Tal vez)", 2),
        RiskOption("Poco probable (Casi seguro que no)", 3),
        RiskOption("No, intacto (Lo dejo invertido)", 4)
    ))
)

// DCA simulator calculations
fun calculateSimulator(initial: Double, monthly: Double, years: Int, annualRate: Double): SimResult {
    val months = years * 12
    val monthlyRate = (1.0 + annualRate).pow(1.0 / 12.0) - 1.0
    val lumpSumBalance = initial * (1.0 + annualRate).pow(years.toDouble())
    var dcaBalance = initial
    var totalInvestedDca = initial

    for (i in 0 until months) {
        dcaBalance = dcaBalance * (1.0 + monthlyRate) + monthly
        totalInvestedDca += monthly
    }
    return SimResult(lumpSumBalance, dcaBalance, totalInvestedDca)
}

data class PriceAlert(
    val id: String,
    val assetId: String,
    val condition: String, // "above" or "below"
    val targetPrice: Double,
    var triggered: Boolean,
    val createdAt: String
)

data class NewsSentiment(
    val label: String, // "Alcista", "Bajista", "Neutral"
    val score: Int,
    val className: String // "pos", "neg", "neutral"
)

data class NewsItem(
    val id: String,
    val title: String,
    val link: String,
    val pubDate: String,
    val description: String,
    val sentiment: NewsSentiment,
    val coins: List<String>
)
