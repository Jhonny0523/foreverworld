package com.miscolandia.events;

import com.google.gson.JsonObject;
import com.miscolandia.config.ModConfig;
import com.miscolandia.holidays.HolidayCalendar;
import com.miscolandia.supabase.SupabaseService;
import com.miscolandia.util.TextUtil;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

public class EventEngine {
	public record EventDef(
		String id,
		String name,
		String category, // "combate" | "cosmos" | "mundo" | "festivos"
		int minEra,
		int weight,
		int durationMin,
		int tickSec,
		String phase, // "any", "day", "night", "manual"
		String desc,
		BossEvent.BossBarColor barColor,
		ChatFormatting textColor
	) {}

	private record GiftSpec(String itemId, int count, String displayName, String loreLine) {}

	private static class Meteor {
		final ServerLevel level;
		double x, y, z;
		final double vx, vy, vz, targetY;
		final UUID blockUuid;
		int life = 0;

		Meteor(ServerLevel level, double x, double y, double z, double vx, double vy, double vz, double targetY, UUID blockUuid) {
			this.level = level;
			this.x = x; this.y = y; this.z = z;
			this.vx = vx; this.vy = vy; this.vz = vz;
			this.targetY = targetY;
			this.blockUuid = blockUuid;
		}
	}

	private static class StarBeacon {
		final ServerLevel level;
		final double x, y, z;
		final UUID displayUuid;
		final UUID crystalUuid;
		final boolean treasureChest;
		long expiresAt;

		StarBeacon(ServerLevel level, double x, double y, double z, UUID displayUuid, UUID crystalUuid, boolean treasureChest, long expiresAt) {
			this.level = level;
			this.x = x; this.y = y; this.z = z;
			this.displayUuid = displayUuid;
			this.crystalUuid = crystalUuid;
			this.treasureChest = treasureChest;
			this.expiresAt = expiresAt;
		}
	}

	private static class ArcaneRift {
		final ServerLevel level;
		final double x, y, z;
		long expiresAt;

		ArcaneRift(ServerLevel level, double x, double y, double z, long expiresAt) {
			this.level = level;
			this.x = x; this.y = y; this.z = z;
			this.expiresAt = expiresAt;
		}
	}

	// 48 eventos totales (100% vanilla-safe):
	// - 38 espontaneos aleatorios: 28 en Era 1 + 10 en Era 2 (0 en Era 3+ para disfrutarlos desde ya)
	// - 10 festivos colombianos y de temporada: TODOS phase="manual", weight=0 (solo a demanda del admin)
	public static final List<EventDef> CATALOG = List.of(
		// --- COMBATE (12: 7 Era 1 + 5 Era 2) ---
		new EventDef("luna_sangre", "Luna de Sangre: Asedio Carmesí", "combate", 1, 9, 4, 22, "night",
			"Niebla carmesí, rayos visuales y un Heraldo gigante de la Luna Carmesí (equipo sin drops).", BossEvent.BossBarColor.RED, ChatFormatting.RED),
		new EventDef("niebla_ancestral", "Niebla Ancestral", "combate", 1, 8, 3, 22, "night",
			"Bruma densa alrededor de los jugadores con arqueros espectrales (equipo sin drops).", BossEvent.BossBarColor.WHITE, ChatFormatting.GRAY),
		new EventDef("emboscada_saqueadores", "Emboscada de Saqueadores", "combate", 1, 8, 3, 22, "day",
			"Suena el cuerno saqueador: patrulla y Capitán de la Emboscada irrumpen en el día (sin drops).", BossEvent.BossBarColor.RED, ChatFormatting.DARK_RED),
		new EventDef("enjambre_nocturno", "Enjambre Nocturno", "combate", 1, 8, 3, 20, "night",
			"Arañas y arañas de cueva emergen de la noche; los defensores reciben Fuerza I y Visión Nocturna.", BossEvent.BossBarColor.PURPLE, ChatFormatting.DARK_PURPLE),
		new EventDef("marcha_huesos", "Marcha de los Huesos", "combate", 1, 8, 3, 22, "night",
			"Legión de esqueletos y errantes comandada por el Arquero Milenario (sin drops).", BossEvent.BossBarColor.WHITE, ChatFormatting.GRAY),
		new EventDef("vigilia_ahogados", "Vigilia de los Ahogados", "combate", 1, 7, 3, 22, "night",
			"Marea inquieta con ahogados nocturnos y Respiración Acuática para los exploradores.", BossEvent.BossBarColor.BLUE, ChatFormatting.DARK_AQUA),
		new EventDef("caza_nocturna", "Noche de Cacería", "combate", 1, 8, 3, 20, "night",
			"Los héroes ganan Fuerza + Velocidad mientras acechan hordas y el Alfa de la Caza.", BossEvent.BossBarColor.RED, ChatFormatting.GOLD),
		new EventDef("aliento_pantano", "Aliento del Pantano", "combate", 2, 7, 3, 20, "night",
			"Bruma espesa con bogged, slimes y brujas; otorga Resistencia I para sostener la línea.", BossEvent.BossBarColor.GREEN, ChatFormatting.DARK_GREEN),
		new EventDef("asedio_cobre", "Asedio de Chispas", "combate", 2, 7, 3, 20, "any",
			"Chispas eléctricas, relámpagos y asedio con Velocidad I para los defensores.", BossEvent.BossBarColor.YELLOW, ChatFormatting.GOLD),
		new EventDef("legion_ceniza", "Legión de Ceniza", "combate", 2, 6, 3, 22, "night",
			"Lluvia de ceniza ardiente y el Centurión de Ceniza (otorga Ignifugación a jugadores).", BossEvent.BossBarColor.RED, ChatFormatting.GOLD),
		new EventDef("eclipse_sombras", "Eclipse de Sombras", "combate", 2, 6, 4, 22, "night",
			"Penumbra de sculk, oscuridad breve y el Espectro del Eclipse (mini-jefe sin drops).", BossEvent.BossBarColor.PURPLE, ChatFormatting.DARK_PURPLE),
		new EventDef("cazadores_vacio", "Cazadores del Vacío", "combate", 2, 6, 3, 22, "night",
			"Portales resonantes atraen Endermen y otorgan Caída Lenta + Visión Nocturna.", BossEvent.BossBarColor.PURPLE, ChatFormatting.LIGHT_PURPLE),

		// --- COSMOS & CLIMA (11: 10 Era 1 + 1 Era 2) ---
		new EventDef("lluvia_meteoros", "Lluvia de Meteoros Celestiales", "cosmos", 1, 10, 3, 12, "night",
			"Meteoros surcan el cielo, impactan sin destruir bloques y dejan Fragmentos Estelares reclamables.", BossEvent.BossBarColor.BLUE, ChatFormatting.AQUA),
		new EventDef("aurora_boreal", "Aurora Boreal", "cosmos", 1, 9, 3, 15, "night",
			"Cintas de luz verde, cian y violeta flotan en lo alto con acordes de amatista y bendición nocturna.", BossEvent.BossBarColor.GREEN, ChatFormatting.GREEN),
		new EventDef("tormenta_arcana", "Tormenta Arcana", "cosmos", 1, 9, 3, 16, "any",
			"Hélices arcanas, relámpagos en el horizonte y Grietas que otorgan Velocidad II + Prisa II.", BossEvent.BossBarColor.PURPLE, ChatFormatting.LIGHT_PURPLE),
		new EventDef("gravedad_lunar", "Gravedad Lunar", "cosmos", 1, 8, 3, 12, "night",
			"La luna aligera los pasos: Super Salto II, Caída Lenta y destellos plateados.", BossEvent.BossBarColor.WHITE, ChatFormatting.AQUA),
		new EventDef("viento_solar", "Viento Solar", "cosmos", 1, 8, 3, 14, "day",
			"Corrientes doradas recorren el cielo trayendo Velocidad II, Prisa e Ignifugación.", BossEvent.BossBarColor.YELLOW, ChatFormatting.GOLD),
		new EventDef("espejismo_desierto", "Espejismo Dorado", "cosmos", 1, 7, 3, 14, "day",
			"Brillo cálido en el horizonte que concede Velocidad, Suerte y Absorción I.", BossEvent.BossBarColor.YELLOW, ChatFormatting.YELLOW),
		new EventDef("tormenta_electrica", "Tormenta Eléctrica", "cosmos", 1, 8, 3, 14, "any",
			"Relámpagos teatrales sin fuego ni daño con chispas eléctricas y carga de Velocidad II.", BossEvent.BossBarColor.BLUE, ChatFormatting.AQUA),
		new EventDef("marea_brava", "Marea Brava & Canto del Océano", "cosmos", 1, 7, 3, 14, "any",
			"Géiseres marinos, burbujas náuticas, Gracia del Delfín y Respiración Acuática.", BossEvent.BossBarColor.BLUE, ChatFormatting.DARK_AQUA),
		new EventDef("brisa_cerezos", "Brisa de Cerezos", "cosmos", 1, 9, 3, 12, "day",
			"Pétalos rosados flotan por todo el mapa trayendo Regeneración y Velocidad suave.", BossEvent.BossBarColor.PINK, ChatFormatting.LIGHT_PURPLE),
		new EventDef("neblina_dorada", "Neblina Dorada", "cosmos", 1, 8, 3, 14, "day",
			"Calma dorada del mediodía: Prisa minera, Saturación y Suerte para trabajar a gusto.", BossEvent.BossBarColor.YELLOW, ChatFormatting.GOLD),
		new EventDef("lluvia_ceniza", "Lluvia de Ceniza Volcánica", "cosmos", 2, 7, 3, 14, "any",
			"Cae ceniza volcánica sobre el mundo templando el espíritu con Ignifugación + Fuerza I.", BossEvent.BossBarColor.RED, ChatFormatting.GOLD),

		// --- MUNDO & EXPLORACIÓN (15: 11 Era 1 + 4 Era 2) ---
		new EventDef("caravana_mercader", "Caravana del Mercader Errante", "mundo", 1, 8, 4, 20, "day",
			"Un Mercader ceremonial con sus llamas aparece cerca de un viajero con coordenadas vivas.", BossEvent.BossBarColor.YELLOW, ChatFormatting.GOLD),
		new EventDef("veta_resonante", "Veta Resonante Subterránea", "mundo", 1, 9, 3, 10, "any",
			"Chispas bajo tierra (Y < 50) señalan vetas de mineral cercanas y otorgan Prisa Minera II.", BossEvent.BossBarColor.YELLOW, ChatFormatting.GOLD),
		new EventDef("bendicion_cosecha", "Bendición de la Tierra", "mundo", 1, 9, 3, 10, "day",
			"Espirales de cerezo y energía esmeralda maduran suavemente cultivos cercanos.", BossEvent.BossBarColor.GREEN, ChatFormatting.GREEN),
		new EventDef("fiebre_pesca", "Fiebre de Pesca", "mundo", 1, 8, 3, 14, "any",
			"Burbujas brillantes en el agua y Suerte II para jornadas legendarias de pesca.", BossEvent.BossBarColor.BLUE, ChatFormatting.AQUA),
		new EventDef("inspiracion_arquitecto", "Inspiración del Arquitecto", "mundo", 1, 9, 3, 14, "day",
			"Prisa II, Velocidad y Caída Lenta: el momento ideal para levantar obras monumentales.", BossEvent.BossBarColor.GREEN, ChatFormatting.AQUA),
		new EventDef("aura_sabiduria", "Aura de Sabiduría", "mundo", 1, 8, 3, 15, "any",
			"Chispas arcanas comparten pequeños orbes de experiencia y Suerte mientras exploras.", BossEvent.BossBarColor.PURPLE, ChatFormatting.LIGHT_PURPLE),
		new EventDef("tesoro_horizonte", "Tesoro en el Horizonte", "mundo", 1, 8, 3, 18, "day",
			"Aparecen balizas doradas cercanas con recompensas vanilla de exploración al cruzarlas.", BossEvent.BossBarColor.YELLOW, ChatFormatting.GOLD),
		new EventDef("canto_abejas", "Canto de las Abejas", "mundo", 1, 8, 3, 12, "day",
			"Gotas doradas de miel nutren campos cercanos y otorgan Regeneración + Saturación.", BossEvent.BossBarColor.YELLOW, ChatFormatting.GOLD),
		new EventDef("vigilia_estelar", "Vigilia Estelar", "mundo", 1, 8, 3, 14, "night",
			"Constelaciones silenciosas iluminan la noche con Visión Nocturna, Regeneración y Suerte.", BossEvent.BossBarColor.BLUE, ChatFormatting.AQUA),
		new EventDef("sendero_explorador", "Sendero del Explorador", "mundo", 1, 8, 3, 14, "day",
			"Estelas de energía impulsan tus expediciones con Velocidad II, Salto y Saturación.", BossEvent.BossBarColor.GREEN, ChatFormatting.GREEN),
		new EventDef("carnaval_miscolandia", "Carnaval de Miscolandia", "mundo", 1, 8, 2, 10, "any",
			"Coreografía de fuegos artificiales, lluvia de pétalos de cerezo, campanas festivas y Suerte.", BossEvent.BossBarColor.PINK, ChatFormatting.GOLD),
		new EventDef("mercado_alegre", "Mercado Alegre", "mundo", 2, 8, 3, 16, "day",
			"Campanas de plaza y buena estrella: Héroe de la Aldea I, Suerte y Velocidad para negociar.", BossEvent.BossBarColor.GREEN, ChatFormatting.GREEN),
		new EventDef("eco_antiguo", "Eco de los Antiguos", "mundo", 2, 8, 3, 15, "any",
			"Susurros antiguos entregan orbes de XP, Resistencia I y Visión Nocturna en cavernas.", BossEvent.BossBarColor.PURPLE, ChatFormatting.DARK_AQUA),
		new EventDef("fiebre_ferroviaria", "Fiebre Ferroviaria", "mundo", 2, 8, 3, 14, "day",
			"Energía de obra pública: Prisa II y Velocidad II para trazar vías, puentes y estaciones.", BossEvent.BossBarColor.YELLOW, ChatFormatting.GOLD),
		new EventDef("bonanza_comercial", "Bonanza Comercial", "mundo", 2, 8, 3, 16, "day",
			"Prosperidad económica compartida: Héroe de la Aldea II y Suerte II en todo el reino.", BossEvent.BossBarColor.YELLOW, ChatFormatting.GOLD),

		// --- FESTIVOS COLOMBIANOS & TEMPORADA (10: TODOS MANUALES, weight=0, phase="manual") ---
		new EventDef("diciembre_magico", "✨ Diciembre Mágico en Miscolandia", "festivos", 1, 0, 4, 12, "manual",
			"Nieve suave, guirnaldas navideñas, villancicos en campana, fuegos artificiales y Buñuelo + Natilla + Farolito.", BossEvent.BossBarColor.GREEN, ChatFormatting.GOLD),
		new EventDef("novena_aguinaldos", "🕯️ La Novena de Aguinaldos", "festivos", 1, 0, 4, 15, "manual",
			"Estrella de Belén en lo alto, anillo de farolitos, gozos y villancicos en el chat, más Buñuelo y Natilla.", BossEvent.BossBarColor.YELLOW, ChatFormatting.GOLD),
		new EventDef("nochebuena_navidad", "🎄 Nochebuena y Aguinaldos", "festivos", 1, 0, 4, 12, "manual",
			"Árbol de Navidad 3D de partículas, nevada mágica, campanas, fuegos artificiales y cofre de Aguinaldos.", BossEvent.BossBarColor.RED, ChatFormatting.GREEN),
		new EventDef("noche_velitas", "🕯️ Noche de las Velitas", "festivos", 1, 0, 4, 12, "manual",
			"Farolitos de luz flotando hacia el cielo nocturno, armonía de campanillas y Velitas de los Deseos.", BossEvent.BossBarColor.YELLOW, ChatFormatting.YELLOW),
		new EventDef("anio_nuevo", "🎆 Año Nuevo y Quema del Viejo", "festivos", 1, 0, 2, 10, "manual",
			"Fuegos artificiales festivos y cuenta regresiva final en vivo de 10 segundos con gran estallido tricolor.", BossEvent.BossBarColor.YELLOW, ChatFormatting.AQUA),
		new EventDef("halloween_brujas", "🎃 Noche de Halloween y Brujas", "festivos", 1, 0, 4, 18, "manual",
			"Niebla espectral, almas azules, Señor de las Calabazas (sin drops) y obsequio de Dulce o Truco.", BossEvent.BossBarColor.PURPLE, ChatFormatting.GOLD),
		new EventDef("amor_amistad", "💛 Amor y Amistad (Colombia)", "festivos", 1, 0, 3, 12, "manual",
			"Lluvia de corazones y pétalos rosados, fuegos festivos y detalle de Amigo Secreto.", BossEvent.BossBarColor.PINK, ChatFormatting.LIGHT_PURPLE),
		new EventDef("veinte_julio", "🇨🇴 20 de Julio · Independencia", "festivos", 1, 0, 3, 12, "manual",
			"Castillos de pólvora tricolor amarillo, azul y rojo con júbilo nacional en todo Miscolandia.", BossEvent.BossBarColor.YELLOW, ChatFormatting.YELLOW),
		new EventDef("san_valentin", "💘 Día de San Valentín", "festivos", 1, 0, 3, 12, "manual",
			"Espirales de corazones, Regeneración amable y pastel festivo de celebración.", BossEvent.BossBarColor.PINK, ChatFormatting.RED),
		new EventDef("furia_pregonero", "📢 La Furia del Pregonero", "festivos", 1, 0, 3, 25, "manual",
			"El Pregonero se cansó de que lo ignoren y mandó al Pregonero Furioso con sus cobradores (sin drops).", BossEvent.BossBarColor.PINK, ChatFormatting.LIGHT_PURPLE)
	);

	private static final Map<String, String> ALIASES = Map.ofEntries(
		Map.entry("lluvia_estrellas", "lluvia_meteoros"),
		Map.entry("meteoros", "lluvia_meteoros"),
		Map.entry("fiebre_minera", "veta_resonante"),
		Map.entry("aurora", "aurora_boreal"),
		Map.entry("caravana", "caravana_mercader"),
		Map.entry("diciembre", "diciembre_magico"),
		Map.entry("novena", "novena_aguinaldos"),
		Map.entry("navidad", "nochebuena_navidad"),
		Map.entry("nochebuena", "nochebuena_navidad"),
		Map.entry("velitas", "noche_velitas"),
		Map.entry("halloween", "halloween_brujas"),
		Map.entry("brujas", "halloween_brujas"),
		Map.entry("amor", "amor_amistad"),
		Map.entry("independencia", "veinte_julio"),
		Map.entry("colombia", "veinte_julio"),
		Map.entry("valentin", "san_valentin"),
		Map.entry("pregonero", "furia_pregonero")
	);

	private static final List<String> NOVENA_VERSES = List.of(
		"Día de Novena: ✨ \"Benignísimo Dios de infinita caridad...\" — ¡Qué gusto ver a Miscolandia reunida!",
		"Gozos ✦ \"¡Dulce Jesús mío, mi niño adorado! ¡Ven a nuestras almas, ven no tardes tanto!\"",
		"Villancico 🎶 \"Tutaina tuturuma, tutaina tuturumaina...\" — Reparto oficial de Buñuelo y Natilla.",
		"Gozos ✦ \"¡Oh sapiencia suma del Dios soberano! Que las luces de diciembre guíen cada obra del mapa.\"",
		"Cierre festivo 🔔 \"A la nanita nana...\" — ¡Feliz Novena en Miscolandia, sigan brillando los farolitos!"
	);

	private static final List<String> DICIEMBRE_WISHES = List.of(
		"❄ ¡Feliz Diciembre en Miscolandia! Farolitos, buñuelos y paz en cada aldea.",
		"🎄 Que las luces navideñas acompañen tus construcciones en el Forever Map.",
		"🎶 Campanas navideñas suenan en lo alto — ¡disfruta el frío mágico sin nieve destructiva!",
		"✨ Brisa decembrina en Miscolandia · Comparte el momento con tus amigos."
	);

	private static final String EVENT_TAG = "fw_evento";
	private static final String BOSS_TAG = "fw_boss";
	private static final int MAX_ALIVE_EVENT_MOBS = 120;
	private static final int[][] RING = {{11, 4}, {-10, 8}, {6, -11}, {-9, -9}, {12, -3}, {-12, 2}, {3, 12}, {-4, -12}};

	private final ModConfig cfg;
	private final SupabaseService supa;
	private final SoundChoreographer soundChoreographer;
	private final SnowfallBlanketManager snowManager;
	private final SantaSleighShow santaSleigh = new SantaSleighShow();
	private final SkySpectacleManager skySpectacle = new SkySpectacleManager();
	private final Random rng = new Random();

	private MinecraftServer server;
	private int tickCounter = 0;
	private EventDef activeEvent;
	private long activeStartedAt;
	private long activeEndsAt;
	private long lastEventEndedAt;
	private long lastWaveAt;
	private String lastCheckedSlotKey = "";
	private ServerBossEvent bossBar;
	private String bossBarNote = "";

	private final List<Meteor> meteors = new ArrayList<>();
	private final List<StarBeacon> beacons = new ArrayList<>();
	private final List<ArcaneRift> rifts = new ArrayList<>();
	private final Set<UUID> giftedPlayers = new HashSet<>();
	private boolean bossSpawnedForCurrentEvent = false;
	private int waveIndex = 0;
	private int lastCountdownSec = -1;
	private ServerLevel starLevel;
	private double starX, starY, starZ;
	private UUID starDisplayUuid;

	public EventEngine(ModConfig cfg, SupabaseService supa) {
		this.cfg = cfg;
		this.supa = supa;
		this.soundChoreographer = new SoundChoreographer(cfg);
		this.snowManager = new SnowfallBlanketManager(cfg);
	}

	public SnowfallBlanketManager snowManager() {
		return snowManager;
	}

	public SoundChoreographer soundChoreographer() {
		return soundChoreographer;
	}

	public static List<EventDef> byCategory(String filter) {
		if (filter == null || filter.isBlank() || filter.equalsIgnoreCase("todos")) return CATALOG;
		String f = filter.toLowerCase();
		if (f.equals("era1")) return CATALOG.stream().filter(e -> !"manual".equals(e.phase()) && e.minEra() == 1).toList();
		if (f.equals("era2")) return CATALOG.stream().filter(e -> !"manual".equals(e.phase()) && e.minEra() == 2).toList();
		return CATALOG.stream().filter(e -> e.category().equalsIgnoreCase(f)).toList();
	}

	public static List<String> allIds() {
		return CATALOG.stream().map(EventDef::id).toList();
	}

	public void registerHooks() {
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (!entity.entityTags().contains(BOSS_TAG) || !(entity.level() instanceof ServerLevel lvl)) return;
			String title = entity.getCustomName() != null ? entity.getCustomName().getString() : "Jefe de Evento";
			lvl.addFreshEntity(new ExperienceOrb(lvl, entity.getX(), entity.getY() + 0.5, entity.getZ(), 45));
			lvl.sendParticles(ParticleTypes.EXPLOSION_EMITTER, entity.getX(), entity.getY() + 1.0, entity.getZ(), 1, 0, 0, 0, 0);
			lvl.playSound(null, entity.getX(), entity.getY(), entity.getZ(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.HOSTILE, 0.9f, 1.1f);
			if (server != null) {
				TextUtil.broadcastBadge(server, "Evento", ChatFormatting.GOLD, "¡" + title + " ha caído! +XP compartida.", ChatFormatting.WHITE);
			}
		});
	}

	public void onServerTick(MinecraftServer srv) {
		this.server = srv;
		tickCounter++;

		String activeId = activeEvent != null ? activeEvent.id() : null;
		String seasonId = cfg.holidayAtmosphereEnabled && cfg.activeSeason != null ? cfg.activeSeason : "off";
		boolean winterEvent = activeId != null && (activeId.equals("diciembre_magico") || activeId.equals("novena_aguinaldos") || activeId.equals("nochebuena_navidad"));
		boolean winterSeason = "diciembre".equalsIgnoreCase(seasonId) || "navidad".equalsIgnoreCase(seasonId);

		soundChoreographer.onServerTick(srv, activeId, seasonId, tickCounter);
		snowManager.onServerTick(srv, winterSeason || winterEvent, winterEvent);

		// 10 FPS coreografía visual/física cuando hay evento activo
		if (activeEvent != null && tickCounter % 2 == 0) {
			runFrameEffects(activeEvent, tickCounter);
		}

		if (tickCounter % 20 != 0) return;

		long now = System.currentTimeMillis();
		if (activeEvent != null) {
			long totalMs = Math.max(1000L, activeEndsAt - activeStartedAt);
			long remMs = Math.max(0L, activeEndsAt - now);
			if (bossBar != null) {
				bossBar.setProgress((float) remMs / (float) totalMs);
				long secs = Math.max(0L, remMs / 1000L);
				String extra = bossBarNote.isBlank() ? "" : " · " + bossBarNote;
				bossBar.setName(Component.literal("✦ " + activeEvent.name() + " · " + formatMmSs(secs) + extra)
					.withStyle(activeEvent.textColor()));
				syncBossBarPlayers();
			}

			// Cuenta regresiva en vivo para Año Nuevo en los últimos 10 segundos
			if (activeEvent.id().equals("anio_nuevo") && remMs > 0L && remMs <= 10_500L) {
				int secLeft = Math.max(1, Math.min(10, (int) Math.ceil(remMs / 1000.0)));
				if (secLeft != lastCountdownSec) {
					lastCountdownSec = secLeft;
					ChatFormatting c = secLeft <= 3 ? ChatFormatting.GOLD : ChatFormatting.AQUA;
					TextUtil.broadcastTitle(server, "⏳ " + secLeft, c, "Año Nuevo en Miscolandia", ChatFormatting.YELLOW, 0, 22, 5);
					TextUtil.playSoundAll(server, "minecraft:block.note_block.bell", 0.9f, 0.9f + (10 - secLeft) * 0.08f);
				}
			}

			if (now >= activeEndsAt) {
				if (activeEvent.id().equals("anio_nuevo")) {
					TextUtil.broadcastTitle(server, "🎆 ¡FELIZ AÑO NUEVO! 🎆", ChatFormatting.GOLD, "¡Por otro año épico en Miscolandia!", ChatFormatting.AQUA, 10, 80, 20);
					TextUtil.spawnCelebrationFireworks(server, 5, new int[]{0xFFD700, 0xFF5555, 0x55FF55, 0x55FFFF, 0xFF55FF});
					TextUtil.playSoundAll(server, "minecraft:block.bell.use", 1.0f, 1.0f);
				}
				stopActiveEvent(true);
				return;
			}
			if (now - lastWaveAt >= activeEvent.tickSec() * 1000L) {
				lastWaveAt = now;
				runEventWave(activeEvent);
			}
			return;
		}

		if (!cfg.eventsEnabled || srv.getPlayerList().getPlayerCount() == 0) return;
		if ((now - lastEventEndedAt) < cfg.eventMinGapMinutes * 60_000L) return;

		maybeScheduleDynamicSlot(now);
	}

	public void onPlayerJoin(ServerPlayer p) {
		if (bossBar != null && activeEvent != null) bossBar.addPlayer(p);
		soundChoreographer.onPlayerJoin(p);
	}

	public void onPlayerLeave(ServerPlayer p) {
		if (bossBar != null) bossBar.removePlayer(p);
	}

	public void shutdown() {
		if (activeEvent != null) stopActiveEvent(false);
		snowManager.saveOnShutdown();
	}

	private void maybeScheduleDynamicSlot(long now) {
		ZonedDateTime co = Instant.ofEpochMilli(now).atZone(ZoneOffset.ofHours(-5));
		int slotMin = Math.max(5, cfg.eventSlotMinutes);
		int minuteOfDay = co.getHour() * 60 + co.getMinute();
		int slotIdx = minuteOfDay / slotMin;
		String slotKey = co.toLocalDate() + "#" + slotIdx;
		if (slotKey.equals(lastCheckedSlotKey)) return;

		byte[] hash = sha256(cfg.worldId + "|" + slotKey);
		int roll = ((hash[0] & 0xFF) * 100) / 256;
		int triggerMinInSlot = (hash[1] & 0xFF) % slotMin;
		int minIntoSlot = minuteOfDay % slotMin;
		if (minIntoSlot < triggerMinInSlot) return;

		lastCheckedSlotKey = slotKey;
		if (roll >= cfg.eventChancePct) return;

		int seed = ((hash[2] & 0xFF) << 8) | (hash[3] & 0xFF);
		EventDef chosen = pickEligibleSpontaneous(seed, true);
		if (chosen != null) startEvent(chosen);
	}

	private EventDef pickEligibleSpontaneous(int seed, boolean allowFallbackAll) {
		if (server == null) return null;
		int eraIdx = currentEraIndex();
		boolean isNight = server.overworld().isDarkOutside();
		List<EventDef> pool = CATALOG.stream()
			.filter(e -> !"manual".equals(e.phase()) && e.weight() > 0 && eraIdx >= e.minEra())
			.filter(e -> "any".equals(e.phase()) || (isNight ? "night".equals(e.phase()) : "day".equals(e.phase())))
			.toList();
		if (pool.isEmpty() && allowFallbackAll) {
			pool = CATALOG.stream()
				.filter(e -> !"manual".equals(e.phase()) && e.weight() > 0 && eraIdx >= e.minEra())
				.toList();
		}
		if (pool.isEmpty()) return null;

		int totalW = pool.stream().mapToInt(EventDef::weight).sum();
		int pick = Math.floorMod(seed, Math.max(1, totalW));
		int acc = 0;
		for (EventDef e : pool) {
			acc += e.weight();
			if (pick < acc) return e;
		}
		return pool.get(0);
	}

	public synchronized String startRandomEvent() {
		EventDef chosen = pickEligibleSpontaneous(rng.nextInt(100_000), true);
		if (chosen == null) return "No hay eventos aleatorios disponibles para la Era actual.";
		if (activeEvent != null) stopActiveEvent(false);
		startEvent(chosen);
		return "Evento aleatorio iniciado: " + chosen.name() + " (" + chosen.id() + ")";
	}

	public synchronized void updateScheduleConfig(int chancePct, int slotMin, int minGapMin) {
		cfg.eventChancePct = Math.max(0, Math.min(100, chancePct));
		if (slotMin > 0) cfg.eventSlotMinutes = Math.max(5, Math.min(240, slotMin));
		if (minGapMin > 0) cfg.eventMinGapMinutes = Math.max(5, Math.min(360, minGapMin));
		cfg.save();
	}

	public synchronized String startEventById(String rawId) {
		String norm = rawId == null ? "" : rawId.toLowerCase().trim();
		String id = ALIASES.getOrDefault(norm, norm);
		EventDef def = CATALOG.stream().filter(e -> e.id().equalsIgnoreCase(id)).findFirst().orElse(null);
		if (def == null) return "Evento desconocido: " + rawId + " (usa /evento lista)";
		if (activeEvent != null) stopActiveEvent(false);
		startEvent(def);
		return "Evento iniciado: " + def.name();
	}

	public synchronized void startEvent(EventDef def) {
		if (server == null) return;
		this.activeEvent = def;
		this.activeStartedAt = System.currentTimeMillis();
		this.activeEndsAt = activeStartedAt + Math.max(1, def.durationMin()) * 60_000L;
		this.lastWaveAt = activeStartedAt;
		this.bossSpawnedForCurrentEvent = false;
		this.bossBarNote = "";
		this.waveIndex = 0;
		this.lastCountdownSec = -1;
		this.giftedPlayers.clear();
		this.meteors.clear();
		this.beacons.clear();
		this.rifts.clear();
		this.starLevel = null;
		this.starDisplayUuid = null;

		bossBar = new ServerBossEvent(
			UUID.randomUUID(),
			Component.literal("✦ " + def.name()).withStyle(def.textColor()),
			def.barColor(),
			BossEvent.BossBarOverlay.PROGRESS
		);
		if (def.id().equals("luna_sangre") || def.id().equals("eclipse_sombras") || def.id().equals("halloween_brujas")) {
			bossBar.setDarkenScreen(true);
			bossBar.setCreateWorldFog(true);
		} else if (def.id().equals("niebla_ancestral") || def.id().equals("aliento_pantano")) {
			bossBar.setCreateWorldFog(true);
		}
		bossBar.setProgress(1.0f);
		syncBossBarPlayers();

		supa.setActiveEventLabel(def.name());
		supa.pushFeed("Evento iniciado: " + def.name());

		String sub = def.id().equals("carnaval_miscolandia") && !HolidayCalendar.activeNow().isEmpty()
			? "¡Edición " + HolidayCalendar.activeNow().get(0).name() + "!"
			: TextUtil.truncate(def.desc(), 70);
		TextUtil.broadcastTitle(server, "✦ " + def.name().toUpperCase(), def.textColor(), sub, ChatFormatting.GRAY, 10, 75, 20);
		TextUtil.broadcastBadge(server, "Evento", def.textColor(), def.name() + ": " + def.desc(), ChatFormatting.WHITE);
		TextUtil.playSoundAll(server,
			def.id().equals("emboscada_saqueadores") ? "minecraft:item.goat_horn.sound.2" : "minecraft:block.beacon.activate",
			0.75f, 1.15f);

		if (def.id().equals("caravana_mercader")) {
			spawnCaravan();
		} else if (def.id().equals("novena_aguinaldos")) {
			spawnNovenaStar();
		}

		soundChoreographer.reset();
		String seasonId = cfg.holidayAtmosphereEnabled && cfg.activeSeason != null ? cfg.activeSeason : "off";
		soundChoreographer.onServerTick(server, def.id(), seasonId, 20);
		skySpectacle.spawnForEvent(server, def.id());
		if (def.id().equals("diciembre_magico") || def.id().equals("novena_aguinaldos") || def.id().equals("nochebuena_navidad")) {
			santaSleigh.start(server);
			snowManager.burstNow(server, 180, 26);
			SoundChoreographer.ringRealChurchBells(server);
		} else if (def.id().equals("noche_velitas") || def.id().equals("anio_nuevo") || def.id().equals("veinte_julio")) {
			SoundChoreographer.ringRealChurchBells(server);
		}

		runEventWave(def);
	}

	public synchronized boolean stopActiveEvent(boolean announce) {
		if (activeEvent == null) return false;
		EventDef prev = activeEvent;
		activeEvent = null;
		lastEventEndedAt = System.currentTimeMillis();
		supa.setActiveEventLabel(null);
		if (bossBar != null) {
			bossBar.removeAllPlayers();
			bossBar = null;
		}
		for (Meteor m : meteors) TextUtil.discardEntity(m.level, m.blockUuid);
		for (StarBeacon b : beacons) {
			TextUtil.discardEntity(b.level, b.displayUuid);
			TextUtil.discardEntity(b.level, b.crystalUuid);
		}
		meteors.clear();
		beacons.clear();
		rifts.clear();
		giftedPlayers.clear();
		santaSleigh.stop(server);
		skySpectacle.clear(server);
		boolean hasActiveSeason = cfg.holidayAtmosphereEnabled && cfg.activeSeason != null && !"off".equalsIgnoreCase(cfg.activeSeason);
		if (!hasActiveSeason) {
			soundChoreographer.stopAll(server);
		} else {
			soundChoreographer.reset();
		}
		boolean keepWinter = cfg.holidayAtmosphereEnabled && cfg.activeSeason != null
			&& ("diciembre".equalsIgnoreCase(cfg.activeSeason) || "navidad".equalsIgnoreCase(cfg.activeSeason));
		if (!keepWinter) {
			snowManager.startMelting();
		}
		if (starLevel != null && starDisplayUuid != null) {
			discardDisplayByUuid(starLevel, starDisplayUuid);
		}
		starLevel = null;
		starDisplayUuid = null;
		cleanupEventEntities();
		if (announce && server != null) {
			TextUtil.broadcastBadge(server, "Evento", prev.textColor(), prev.name() + " ha terminado.", ChatFormatting.GRAY);
		}
		return true;
	}

	/**
	 * Coreografía a 10 FPS (cada 2 ticks): Trineo 3D de Papá Noel, espectáculos 3D en cielo, meteoros y farolitos.
	 */
	private void runFrameEffects(EventDef def, int tick) {
		long now = System.currentTimeMillis();
		List<ServerPlayer> players = allOnlinePlayers();

		if (def.id().equals("diciembre_magico") || def.id().equals("novena_aguinaldos") || def.id().equals("nochebuena_navidad")) {
			santaSleigh.tick(server);
		}
		skySpectacle.tick(server, def.id(), Math.max(0L, activeEndsAt - now));

		// Meteoros en vuelo con bloque 3D girando
		if (!meteors.isEmpty()) {
			Iterator<Meteor> it = meteors.iterator();
			while (it.hasNext()) {
				Meteor m = it.next();
				m.x += m.vx; m.y += m.vy; m.z += m.vz;
				m.life++;
				if (m.blockUuid != null && m.level.getEntity(m.blockUuid) instanceof Display.BlockDisplay bd) {
					bd.setPos(m.x, m.y, m.z);
					TextUtil.updateDisplayTransform(bd, 1.6f, 1.6f, 1.6f, tick * 0.25f, tick * 0.15f, 0f);
				}
				m.level.sendParticles(ParticleTypes.FLAME, m.x, m.y, m.z, 8, 0.3, 0.3, 0.3, 0.02);
				m.level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, m.x, m.y + 0.3, m.z, 4, 0.2, 0.2, 0.2, 0.01);
				m.level.sendParticles(ParticleTypes.END_ROD, m.x, m.y, m.z, 4, 0.2, 0.2, 0.2, 0.03);
				if (m.y <= m.targetY || m.life > 70) {
					TextUtil.discardEntity(m.level, m.blockUuid);
					impactMeteor(m);
					it.remove();
				}
			}
		}

		// Balizas reclamables (Fragmentos Estelares & Tesoros del Horizonte)
		if (!beacons.isEmpty()) {
			Iterator<StarBeacon> it = beacons.iterator();
			while (it.hasNext()) {
				StarBeacon b = it.next();
				if (now >= b.expiresAt) {
					discardDisplayByUuid(b.level, b.displayUuid);
					TextUtil.discardEntity(b.level, b.crystalUuid);
					it.remove();
					continue;
				}
				if (b.crystalUuid != null && b.level.getEntity(b.crystalUuid) instanceof Display.BlockDisplay bd) {
					bd.setPos(b.x, b.y + 1.1 + Math.sin(tick * 0.12) * 0.25, b.z);
					TextUtil.updateDisplayTransform(bd, 0.85f, 0.85f, 0.85f, tick * 0.1f, 0.4f, 0f);
				}
				b.level.sendParticles(b.treasureChest ? ParticleTypes.WAX_ON : ParticleTypes.END_ROD, b.x, b.y + 0.8, b.z, 4, 0.2, 1.8, 0.2, 0.01);
				for (ServerPlayer p : players) {
					if (p.level() == b.level && p.distanceToSqr(b.x, b.y, b.z) <= 6.25) {
						claimStarBeacon(p, b);
						discardDisplayByUuid(b.level, b.displayUuid);
						TextUtil.discardEntity(b.level, b.crystalUuid);
						it.remove();
						break;
					}
				}
			}
		}

		// Grietas Arcanas absorbibles
		if (!rifts.isEmpty()) {
			Iterator<ArcaneRift> it = rifts.iterator();
			while (it.hasNext()) {
				ArcaneRift r = it.next();
				if (now >= r.expiresAt) {
					it.remove();
					continue;
				}
				double ang = (tick * 0.35);
				for (int k = 0; k < 4; k++) {
					double a = ang + k * (Math.PI / 2.0);
					r.level.sendParticles(ParticleTypes.WITCH, r.x + Math.cos(a) * 1.4, r.y + 0.3, r.z + Math.sin(a) * 1.4, 2, 0, 0.1, 0, 0.01);
				}
				for (ServerPlayer p : players) {
					if (p.level() == r.level && p.distanceToSqr(r.x, r.y, r.z) <= 4.0) {
						p.addEffect(new MobEffectInstance(MobEffects.HASTE, 30 * 20, 1, false, true));
						p.addEffect(new MobEffectInstance(MobEffects.SPEED, 30 * 20, 1, false, true));
						TextUtil.sendActionBar(p, "✦ Grieta Arcana absorbida (Velocidad II + Prisa II)", ChatFormatting.LIGHT_PURPLE);
						r.level.playSound(null, r.x, r.y, r.z, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.AMBIENT, 0.9f, 1.4f);
						it.remove();
						break;
					}
				}
			}
		}

		// Coreografías continuas específicas (sin spamear el servidor: pasos de cada 4 ticks = 5 FPS)
		if (tick % 4 != 0) return;

		switch (def.id()) {
			case "aurora_boreal" -> {
				for (ServerPlayer p : players) {
					if (!p.level().dimension().identifier().getPath().equals("overworld")) continue;
					for (int i = 0; i < 8; i++) {
						double px = p.getX() - 14 + i * 4.0;
						double wave = Math.sin((tick * 0.08) + i * 0.7) * 5.0;
						double py = p.getY() + 18.0 + Math.cos((tick * 0.06) + i * 0.5) * 2.5;
						double pz = p.getZ() + wave;
						p.level().sendParticles(i % 2 == 0 ? ParticleTypes.GLOW : ParticleTypes.WAX_OFF, px, py, pz, 3, 0.6, 0.5, 0.6, 0.01);
						p.level().sendParticles(ParticleTypes.SOUL_FIRE_FLAME, px, py - 1.2, pz, 2, 0.5, 0.4, 0.5, 0.01);
					}
				}
			}
			case "tormenta_arcana" -> {
				for (ServerPlayer p : players) {
					double a = tick * 0.25;
					p.level().sendParticles(ParticleTypes.ENCHANT, p.getX() + Math.cos(a) * 2.0, p.getY() + 1.2, p.getZ() + Math.sin(a) * 2.0, 2, 0, 0.1, 0, 0.02);
					p.level().sendParticles(ParticleTypes.PORTAL, p.getX() - Math.cos(a) * 2.0, p.getY() + 1.4, p.getZ() - Math.sin(a) * 2.0, 2, 0, 0.1, 0, 0.02);
				}
			}
			case "diciembre_magico" -> {
				for (ServerPlayer p : players) {
					if (!p.level().dimension().identifier().getPath().equals("overworld")) continue;
					p.level().sendParticles(ParticleTypes.SNOWFLAKE, p.getX(), p.getY() + 5.5, p.getZ(), 10, 6.0, 2.0, 6.0, 0.01);
					double a = tick * 0.12;
					for (int k = 0; k < 4; k++) {
						double ang = a + k * (Math.PI / 2.0);
						var light = switch (k) {
							case 0 -> ParticleTypes.END_ROD;
							case 1 -> ParticleTypes.SMALL_FLAME;
							case 2 -> ParticleTypes.HAPPY_VILLAGER;
							default -> ParticleTypes.CRIMSON_SPORE;
						};
						p.level().sendParticles(light, p.getX() + Math.cos(ang) * 4.5, p.getY() + 2.8, p.getZ() + Math.sin(ang) * 4.5, 1, 0.1, 0.2, 0.1, 0.005);
					}
				}
			}
			case "novena_aguinaldos" -> {
				if (starLevel != null && starDisplayUuid != null) {
					for (double h = 0; h <= 9.0; h += 1.5) {
						starLevel.sendParticles(ParticleTypes.END_ROD, starX, starY + h, starZ, 1, 0.15, 0.15, 0.15, 0.01);
					}
				}
				for (ServerPlayer p : players) {
					if (!p.level().dimension().identifier().getPath().equals("overworld")) continue;
					p.level().sendParticles(ParticleTypes.SNOWFLAKE, p.getX(), p.getY() + 5.0, p.getZ(), 7, 5.5, 2.0, 5.5, 0.01);
					double baseA = tick * 0.06;
					for (int k = 0; k < 6; k++) {
						double ang = baseA + k * (Math.PI / 3.0);
						p.level().sendParticles(ParticleTypes.SMALL_FLAME, p.getX() + Math.cos(ang) * 5.0, p.getY() + 0.6, p.getZ() + Math.sin(ang) * 5.0, 1, 0.05, 0.15, 0.05, 0.005);
					}
				}
			}
			case "nochebuena_navidad" -> {
				for (ServerPlayer p : players) {
					if (!p.level().dimension().identifier().getPath().equals("overworld")) continue;
					p.level().sendParticles(ParticleTypes.SNOWFLAKE, p.getX(), p.getY() + 5.5, p.getZ(), 10, 6.0, 2.0, 6.0, 0.01);
					double tx = p.getX() + 5.5, ty = p.getY(), tz = p.getZ() + 2.5;
					// Árbol de Navidad 3D cónico de 5 niveles + estrella dorada arriba
					for (int tier = 0; tier < 5; tier++) {
						double r = 2.4 - tier * 0.45;
						double y = ty + 0.6 + tier * 1.1;
						for (int k = 0; k < 5; k++) {
							double ang = (tick * 0.10) + tier * 0.4 + k * (Math.PI * 2.0 / 5.0);
							p.level().sendParticles(ParticleTypes.HAPPY_VILLAGER, tx + Math.cos(ang) * r, y, tz + Math.sin(ang) * r, 1, 0.05, 0.05, 0.05, 0.0);
							if ((k + tier) % 2 == 0) {
								p.level().sendParticles(ParticleTypes.FLAME, tx + Math.cos(ang + 0.3) * r, y + 0.1, tz + Math.sin(ang + 0.3) * r, 1, 0, 0, 0, 0.0);
							}
						}
					}
					p.level().sendParticles(ParticleTypes.END_ROD, tx, ty + 6.4, tz, 3, 0.15, 0.15, 0.15, 0.01);
				}
			}
			case "noche_velitas" -> {
				for (ServerPlayer p : players) {
					double rise = ((tick % 40) / 40.0) * 5.0;
					for (int k = 0; k < 4; k++) {
						double ang = (tick * 0.04) + k * (Math.PI / 2.0);
						double lx = p.getX() + Math.cos(ang) * 5.0;
						double lz = p.getZ() + Math.sin(ang) * 5.0;
						p.level().sendParticles(ParticleTypes.SMALL_FLAME, lx, p.getY() + 1.0 + rise, lz, 2, 0.1, 0.1, 0.1, 0.01);
						p.level().sendParticles(ParticleTypes.END_ROD, lx, p.getY() + 1.3 + rise, lz, 1, 0.05, 0.1, 0.05, 0.02);
					}
				}
			}
			default -> {}
		}
	}

	private void impactMeteor(Meteor m) {
		m.level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, m.x, m.targetY + 0.4, m.z, 1, 0, 0, 0, 0);
		m.level.sendParticles(ParticleTypes.END_ROD, m.x, m.targetY + 0.5, m.z, 25, 2.2, 0.6, 2.2, 0.08);
		m.level.playSound(null, m.x, m.targetY, m.z, SoundEvents.GENERIC_EXPLODE, SoundSource.AMBIENT, 0.6f, 1.3f);

		for (Entity e : m.level.getAllEntities()) {
			if (e instanceof Mob && e.distanceToSqr(m.x, m.targetY, m.z) <= 36.0) {
				double dx = e.getX() - m.x;
				double dz = e.getZ() - m.z;
				double len = Math.max(0.5, Math.hypot(dx, dz));
				e.push(dx / len * 0.8, 0.45, dz / len * 0.8);
			}
		}

		if (beacons.size() < 4) {
			UUID dispId = spawnTextBanner(m.level, m.x, m.targetY + 2.1, m.z,
				Component.literal("✦ Fragmento Estelar (pasa cerca) ✦").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
			UUID crysId = TextUtil.spawnBlockDisplay(m.level, m.x, m.targetY + 1.0, m.z,
				Blocks.AMETHYST_BLOCK.defaultBlockState(), 0.85f, 0.85f, 0.85f, 0f, 0f, 0f, EVENT_TAG);
			beacons.add(new StarBeacon(m.level, m.x, m.targetY, m.z, dispId, crysId, false, System.currentTimeMillis() + 45_000L));
		}
	}

	private void claimStarBeacon(ServerPlayer p, StarBeacon b) {
		p.giveExperiencePoints(b.treasureChest ? 18 : 12);
		p.addEffect(new MobEffectInstance(MobEffects.LUCK, 120 * 20, b.treasureChest ? 1 : 0, false, true));
		p.addEffect(new MobEffectInstance(MobEffects.SPEED, 60 * 20, 0, false, true));
		p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0f, 1.4f);
		p.level().sendParticles(ParticleTypes.END_ROD, p.getX(), p.getY() + 1.0, p.getZ(), 20, 0.5, 0.6, 0.5, 0.08);

		String[] curioIds = b.treasureChest
			? new String[]{"minecraft:emerald", "minecraft:gold_ingot", "minecraft:amethyst_shard", "minecraft:experience_bottle"}
			: new String[]{"minecraft:amethyst_shard", "minecraft:glowstone_dust", "minecraft:experience_bottle"};
		String pick = curioIds[rng.nextInt(curioIds.length)];
		Item item = BuiltInRegistries.ITEM.getOptional(Identifier.tryParse(pick)).orElse(null);
		if (item != null) {
			ItemStack st = new ItemStack(item, 1 + rng.nextInt(2));
			if (!p.getInventory().add(st)) {
				p.level().addFreshEntity(new ItemEntity(p.level(), p.getX(), p.getY() + 0.5, p.getZ(), st));
			}
		}
		TextUtil.sendBadge(p, b.treasureChest ? "Tesoro" : "Meteoro", ChatFormatting.GOLD,
			b.treasureChest ? "¡Encontraste una baliza de Tesoro del Horizonte (+XP y botín vanilla)!"
				: "¡Recogiste un Fragmento Estelar (+XP y brillo estelar)!", ChatFormatting.WHITE);
	}

	private UUID spawnTextBanner(ServerLevel lvl, double x, double y, double z, Component text) {
		EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.withDefaultNamespace("text_display")).orElse(null);
		if (type == null || !(type.create(lvl, EntitySpawnReason.EVENT) instanceof Display.TextDisplay disp)) return null;
		disp.setPos(x, y, z);
		disp.setText(text);
		disp.setBillboardConstraints(Display.BillboardConstraints.CENTER);
		disp.addTag(EVENT_TAG);
		lvl.addFreshEntity(disp);
		return disp.getUUID();
	}

	private void discardDisplayByUuid(ServerLevel lvl, UUID id) {
		if (lvl == null || id == null) return;
		Entity ent = lvl.getEntity(id);
		if (ent != null) ent.discard();
	}

	private void runEventWave(EventDef def) {
		if (server == null) return;
		int era = currentEraIndex();
		List<ServerPlayer> players = allOnlinePlayers();
		List<ServerPlayer> survivalTargets = survivalPlayers();
		if (players.isEmpty()) return;
		waveIndex++;

		switch (def.id()) {
			// --- COMBATE ---
			case "luna_sangre" -> {
				burstAll(players, ParticleTypes.CRIMSON_SPORE, 32, 5, 2, 5, 0.03, ParticleTypes.ASH, 18);
				for (ServerPlayer p : players) if (rng.nextInt(2) == 0) spawnVisualLightningNear(p, 16);
				spawnEventHorde(players, era, List.of("zombie", "husk", "skeleton", "creeper"), 2);
				onceMiniBoss(players, "zombie", "⚔ Heraldo de la Luna Carmesí", ChatFormatting.RED, 1.35, 36.0 + era * 4.0, null);
			}
			case "niebla_ancestral" -> {
				burstAll(players, ParticleTypes.CAMPFIRE_COSY_SMOKE, 25, 6, 1, 6, 0.01, ParticleTypes.WHITE_ASH, 18);
				spawnEventHorde(players, era, List.of("skeleton", "stray", "zombie"), 1);
			}
			case "emboscada_saqueadores" -> {
				TextUtil.playSoundAll(server, "minecraft:item.goat_horn.sound.2", 0.7f, 1.0f);
				spawnEventHorde(players, era, List.of("pillager", "vindicator"), 2);
				onceMiniBoss(players, "vindicator", "⚔ Capitán de la Emboscada", ChatFormatting.DARK_RED, 1.25, 34.0 + era * 3.0, null);
			}
			case "enjambre_nocturno" -> {
				burstAll(players, ParticleTypes.WITCH, 18, 4, 1.2, 4, 0.03, null, 0);
				buffAll(players, MobEffects.STRENGTH, 18, 0, MobEffects.NIGHT_VISION, 22, 0, null, 0);
				spawnEventHorde(players, era, List.of("spider", "cave_spider"), 2);
			}
			case "marcha_huesos" -> {
				burstAll(players, ParticleTypes.WHITE_ASH, 22, 5, 1.5, 5, 0.02, null, 0);
				spawnEventHorde(players, era, List.of("skeleton", "stray"), 2);
				onceMiniBoss(players, "stray", "☠ Arquero Milenario", ChatFormatting.GRAY, 1.3, 36.0 + era * 3.0, null);
			}
			case "vigilia_ahogados" -> {
				burstAll(players, ParticleTypes.SPLASH, 24, 4, 1, 4, 0.08, ParticleTypes.BUBBLE_POP, 12);
				buffAll(players, MobEffects.WATER_BREATHING, 22, 0, MobEffects.NIGHT_VISION, 22, 0, null, 0);
				spawnEventHorde(players, era, List.of("drowned"), 2);
			}
			case "caza_nocturna" -> {
				buffAll(players, MobEffects.STRENGTH, 20, 0, MobEffects.SPEED, 20, 0, MobEffects.NIGHT_VISION, 20);
				spawnEventHorde(players, era, List.of("zombie", "skeleton"), 2);
				onceMiniBoss(players, "zombie", "🐺 Alfa de la Caza", ChatFormatting.GOLD, 1.25, 32.0 + era * 3.0, null);
			}
			case "aliento_pantano" -> {
				burstAll(players, ParticleTypes.WITCH, 20, 4, 1, 4, 0.03, ParticleTypes.BUBBLE_POP, 12);
				buffAll(players, MobEffects.RESISTANCE, 20, 0, null, 0, 0, null, 0);
				spawnEventHorde(players, era, List.of("bogged", "slime", "witch"), 2);
			}
			case "asedio_cobre" -> {
				burstAll(players, ParticleTypes.ELECTRIC_SPARK, 22, 4, 1.5, 4, 0.05, ParticleTypes.COPPER_FIRE_FLAME, 12);
				for (ServerPlayer p : players) if (rng.nextBoolean()) spawnVisualLightningNear(p, 15);
				buffAll(players, MobEffects.SPEED, 18, 0, null, 0, 0, null, 0);
				spawnEventHorde(players, era, List.of("husk", "zombie", "creeper"), 2);
			}
			case "legion_ceniza" -> {
				burstAll(players, ParticleTypes.ASH, 24, 5, 1.5, 5, 0.02, ParticleTypes.FLAME, 10);
				buffAll(players, MobEffects.FIRE_RESISTANCE, 25, 0, null, 0, 0, null, 0);
				spawnEventHorde(players, era, List.of("husk", "skeleton"), 2);
				onceMiniBoss(players, "husk", "🔥 Centurión de Ceniza", ChatFormatting.GOLD, 1.35, 38.0 + era * 4.0, null);
			}
			case "eclipse_sombras" -> {
				for (ServerPlayer p : players) {
					p.level().sendParticles(ParticleTypes.SCULK_SOUL, p.getX(), p.getY() + 1.5, p.getZ(), 20, 4, 1.5, 4, 0.03);
					if (rng.nextInt(3) == 0) p.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 5 * 20, 0, false, true));
				}
				spawnEventHorde(players, era, List.of("skeleton", "bogged", "witch"), 2);
				onceMiniBoss(players, "wither_skeleton", "☠ Espectro del Eclipse", ChatFormatting.DARK_PURPLE, 1.35, 40.0 + era * 4.0, null);
			}
			case "cazadores_vacio" -> {
				burstAll(players, ParticleTypes.REVERSE_PORTAL, 24, 4, 1.5, 4, 0.04, ParticleTypes.PORTAL, 16);
				buffAll(players, MobEffects.SLOW_FALLING, 20, 0, MobEffects.NIGHT_VISION, 22, 0, null, 0);
				spawnEventHorde(players, era, List.of("enderman", "skeleton"), 1);
			}

			// --- COSMOS & CLIMA ---
			case "lluvia_meteoros" -> {
				for (ServerPlayer p : players) {
					if (!p.level().dimension().identifier().getPath().equals("overworld")) continue;
					double tx = p.getX() + rng.nextInt(29) - 14;
					double tz = p.getZ() + rng.nextInt(29) - 14;
					double ty = p.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, (int) tx, (int) tz);
					double sy = ty + 28.0, sx = tx - 14.0 + rng.nextInt(9), sz = tz - 10.0 + rng.nextInt(9);
					UUID boulder = TextUtil.spawnBlockDisplay(p.level(), sx, sy, sz, Blocks.MAGMA_BLOCK.defaultBlockState(), 1.6f, 1.6f, 1.6f, 0f, 0f, 0f, EVENT_TAG);
					meteors.add(new Meteor(p.level(), sx, sy, sz, (tx - sx) / 22.0, (ty - sy) / 22.0, (tz - sz) / 22.0, ty, boulder));
					p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 25 * 20, 0, false, true));
				}
			}
			case "aurora_boreal" -> {
				float[] pent = {0.8f, 1.0f, 1.12f, 1.33f, 1.5f};
				TextUtil.playSoundAll(server, "minecraft:block.amethyst_block.chime", 0.7f, pent[rng.nextInt(pent.length)]);
				buffAll(players, MobEffects.NIGHT_VISION, 25, 0, MobEffects.REGENERATION, 12, 0, MobEffects.SLOW_FALLING, 12);
			}
			case "tormenta_arcana" -> {
				for (ServerPlayer p : players) {
					if (rng.nextBoolean()) spawnVisualLightningNear(p, 18);
					if (rifts.size() < 4 && p.level().dimension().identifier().getPath().equals("overworld")) {
						int rx = (int) Math.floor(p.getX()) + rng.nextInt(21) - 10;
						int rz = (int) Math.floor(p.getZ()) + rng.nextInt(21) - 10;
						int ry = p.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, rx, rz);
						rifts.add(new ArcaneRift(p.level(), rx + 0.5, ry, rz + 0.5, System.currentTimeMillis() + 30_000L));
					}
				}
			}
			case "gravedad_lunar" -> {
				burstAll(players, ParticleTypes.END_ROD, 22, 4, 2, 4, 0.04, ParticleTypes.CLOUD, 10);
				buffAll(players, MobEffects.JUMP_BOOST, 18, 1, MobEffects.SLOW_FALLING, 18, 0, MobEffects.NIGHT_VISION, 20);
			}
			case "viento_solar" -> {
				burstAll(players, ParticleTypes.FLAME, 18, 4, 1.5, 4, 0.03, ParticleTypes.WAX_ON, 14);
				buffAll(players, MobEffects.SPEED, 18, 1, MobEffects.HASTE, 18, 0, MobEffects.FIRE_RESISTANCE, 20);
			}
			case "espejismo_desierto" -> {
				burstAll(players, ParticleTypes.WAX_ON, 22, 5, 1, 5, 0.02, ParticleTypes.END_ROD, 10);
				buffAll(players, MobEffects.SPEED, 18, 0, MobEffects.LUCK, 20, 0, MobEffects.ABSORPTION, 20);
			}
			case "tormenta_electrica" -> {
				for (ServerPlayer p : players) {
					spawnVisualLightningNear(p, 16);
					p.level().sendParticles(ParticleTypes.ELECTRIC_SPARK, p.getX(), p.getY() + 1.5, p.getZ(), 20, 4, 1.5, 4, 0.06);
				}
				buffAll(players, MobEffects.SPEED, 18, 1, MobEffects.NIGHT_VISION, 20, 0, null, 0);
			}
			case "marea_brava" -> {
				burstAll(players, ParticleTypes.SPLASH, 24, 3, 1, 3, 0.1, ParticleTypes.NAUTILUS, 10);
				buffAll(players, MobEffects.DOLPHINS_GRACE, 20, 0, MobEffects.WATER_BREATHING, 20, 0, MobEffects.LUCK, 20);
			}
			case "brisa_cerezos" -> {
				burstAll(players, ParticleTypes.CHERRY_LEAVES, 34, 6, 2, 6, 0.04, ParticleTypes.HAPPY_VILLAGER, 10);
				buffAll(players, MobEffects.REGENERATION, 14, 0, MobEffects.SPEED, 16, 0, null, 0);
			}
			case "neblina_dorada" -> {
				burstAll(players, ParticleTypes.WAX_ON, 20, 5, 1.2, 5, 0.02, ParticleTypes.CLOUD, 10);
				buffAll(players, MobEffects.HASTE, 18, 0, MobEffects.SATURATION, 6, 0, MobEffects.LUCK, 20);
			}
			case "lluvia_ceniza" -> {
				burstAll(players, ParticleTypes.ASH, 28, 6, 2, 6, 0.02, ParticleTypes.WHITE_ASH, 18);
				buffAll(players, MobEffects.FIRE_RESISTANCE, 20, 0, MobEffects.STRENGTH, 18, 0, null, 0);
			}

			// --- MUNDO & EXPLORACIÓN ---
			case "caravana_mercader" -> {
				for (Entity e : server.overworld().getAllEntities()) {
					if (e instanceof WanderingTrader && e.entityTags().contains(EVENT_TAG)) {
						server.overworld().sendParticles(ParticleTypes.HAPPY_VILLAGER, e.getX(), e.getY() + 1.2, e.getZ(), 10, 0.8, 0.6, 0.8, 0.02);
						server.overworld().sendParticles(ParticleTypes.WAX_ON, e.getX(), e.getY() + 1.0, e.getZ(), 6, 0.6, 0.6, 0.6, 0.02);
					}
				}
			}
			case "veta_resonante" -> {
				for (ServerPlayer p : players) {
					if (p.getY() < 50) {
						p.addEffect(new MobEffectInstance(MobEffects.HASTE, 18 * 20, 1, false, true));
						p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 18 * 20, 0, false, true));
						pulseNearestOre(p);
					}
				}
			}
			case "bendicion_cosecha" -> {
				burstAll(players, ParticleTypes.CHERRY_LEAVES, 24, 5, 1.5, 5, 0.03, ParticleTypes.HAPPY_VILLAGER, 14);
				buffAll(players, MobEffects.SATURATION, 5, 0, null, 0, 0, null, 0);
				for (ServerPlayer p : players) boostNearbyCrops(p);
			}
			case "fiebre_pesca" -> {
				burstAll(players, ParticleTypes.BUBBLE_POP, 18, 3, 0.8, 3, 0.04, ParticleTypes.HAPPY_VILLAGER, 10);
				buffAll(players, MobEffects.LUCK, 20, 1, MobEffects.WATER_BREATHING, 20, 0, MobEffects.DOLPHINS_GRACE, 20);
			}
			case "inspiracion_arquitecto" -> {
				burstAll(players, ParticleTypes.WAX_OFF, 18, 4, 1.5, 4, 0.02, ParticleTypes.END_ROD, 10);
				buffAll(players, MobEffects.HASTE, 20, 1, MobEffects.SPEED, 18, 0, MobEffects.SLOW_FALLING, 18);
			}
			case "aura_sabiduria" -> {
				burstAll(players, ParticleTypes.ENCHANT, 26, 3, 1.5, 3, 0.06, null, 0);
				buffAll(players, MobEffects.LUCK, 20, 0, MobEffects.NIGHT_VISION, 20, 0, null, 0);
				for (ServerPlayer p : players) {
					p.level().addFreshEntity(new ExperienceOrb(p.level(), p.getX(), p.getY() + 1.2, p.getZ(), 6));
				}
			}
			case "tesoro_horizonte" -> {
				for (ServerPlayer p : players) {
					if (beacons.size() >= 3 || !p.level().dimension().identifier().getPath().equals("overworld")) continue;
					int bx = (int) Math.floor(p.getX()) + rng.nextInt(33) - 16;
					int bz = (int) Math.floor(p.getZ()) + rng.nextInt(33) - 16;
					int by = p.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
					UUID dispId = spawnTextBanner(p.level(), bx + 0.5, by + 2.2, bz + 0.5,
						Component.literal("✦ Cofre del Horizonte (pasa cerca) ✦").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
					UUID crysId = TextUtil.spawnBlockDisplay(p.level(), bx + 0.5, by + 1.1, bz + 0.5,
						Blocks.GOLD_BLOCK.defaultBlockState(), 0.9f, 0.9f, 0.9f, 0f, 0f, 0f, EVENT_TAG);
					beacons.add(new StarBeacon(p.level(), bx + 0.5, by, bz + 0.5, dispId, crysId, true, System.currentTimeMillis() + 50_000L));
				}
			}
			case "canto_abejas" -> {
				burstAll(players, ParticleTypes.FALLING_HONEY, 20, 4, 1.5, 4, 0.02, ParticleTypes.CHERRY_LEAVES, 16);
				buffAll(players, MobEffects.REGENERATION, 12, 0, MobEffects.SATURATION, 5, 0, null, 0);
				for (ServerPlayer p : players) boostNearbyCrops(p);
			}
			case "vigilia_estelar" -> {
				burstAll(players, ParticleTypes.END_ROD, 18, 5, 3, 5, 0.02, ParticleTypes.GLOW, 14);
				buffAll(players, MobEffects.NIGHT_VISION, 22, 0, MobEffects.REGENERATION, 12, 0, MobEffects.LUCK, 20);
			}
			case "sendero_explorador" -> {
				burstAll(players, ParticleTypes.WAX_OFF, 18, 4, 1, 4, 0.03, ParticleTypes.END_ROD, 10);
				buffAll(players, MobEffects.SPEED, 20, 1, MobEffects.JUMP_BOOST, 20, 0, MobEffects.SATURATION, 5);
			}
			case "carnaval_miscolandia" -> {
				float[] notes = {1.0f, 1.12f, 1.26f, 1.5f, 1.78f};
				TextUtil.playSoundAll(server, "minecraft:block.note_block.chime", 0.9f, notes[rng.nextInt(notes.length)]);
				TextUtil.spawnCelebrationFireworks(server, 3, new int[]{0xFFD700, 0x00FF88, 0xFF55FF, 0x55FFFF});
				burstAll(players, ParticleTypes.CHERRY_LEAVES, 30, 5, 1.5, 5, 0.05, null, 0);
				buffAll(players, MobEffects.SPEED, 16, 0, MobEffects.JUMP_BOOST, 16, 0, MobEffects.LUCK, 20);
			}
			case "mercado_alegre" -> {
				TextUtil.playSoundAll(server, "minecraft:block.amethyst_block.chime", 0.75f, 1.2f);
				burstAll(players, ParticleTypes.HAPPY_VILLAGER, 20, 4, 1.2, 4, 0.02, ParticleTypes.WAX_ON, 12);
				buffAll(players, MobEffects.HERO_OF_THE_VILLAGE, 24, 0, MobEffects.LUCK, 22, 0, MobEffects.SPEED, 18);
			}
			case "eco_antiguo" -> {
				burstAll(players, ParticleTypes.SCULK_SOUL, 16, 4, 1.5, 4, 0.02, ParticleTypes.ENCHANT, 16);
				buffAll(players, MobEffects.NIGHT_VISION, 22, 0, MobEffects.RESISTANCE, 18, 0, null, 0);
				for (ServerPlayer p : players) {
					p.level().addFreshEntity(new ExperienceOrb(p.level(), p.getX(), p.getY() + 1.1, p.getZ(), 5));
				}
			}
			case "fiebre_ferroviaria" -> {
				burstAll(players, ParticleTypes.ELECTRIC_SPARK, 18, 4, 1, 4, 0.04, ParticleTypes.WAX_ON, 12);
				buffAll(players, MobEffects.HASTE, 20, 1, MobEffects.SPEED, 20, 1, null, 0);
			}
			case "bonanza_comercial" -> {
				TextUtil.playSoundAll(server, "minecraft:block.bell.use", 0.7f, 1.3f);
				burstAll(players, ParticleTypes.WAX_ON, 22, 4, 1.5, 4, 0.03, ParticleTypes.HAPPY_VILLAGER, 14);
				buffAll(players, MobEffects.HERO_OF_THE_VILLAGE, 24, 1, MobEffects.LUCK, 24, 1, null, 0);
			}

			// --- FESTIVOS COLOMBIANOS & TEMPORADA (MANUALES) ---
			case "diciembre_magico" -> {
				if (waveIndex % 2 == 1) {
					TextUtil.spawnCelebrationFireworks(server, 3, new int[]{0xE53935, 0x2E7D32, 0xFFD700, 0xFFFFFF});
				}
				String wish = DICIEMBRE_WISHES.get((waveIndex - 1) % DICIEMBRE_WISHES.size());
				TextUtil.broadcastBadge(server, "Diciembre", ChatFormatting.GOLD, wish, ChatFormatting.WHITE);
				buffAll(players, MobEffects.LUCK, 22, 0, MobEffects.REGENERATION, 12, 0, MobEffects.SPEED, 18);
				grantBundleOnce(players, List.of(
					new GiftSpec("minecraft:cookie", 2, "🍪 Buñuelo Navideño", "Receta oficial de Diciembre en Miscolandia"),
					new GiftSpec("minecraft:pumpkin_pie", 1, "🍮 Natilla de Miscolandia", "Hecha con canela y espíritu navideño"),
					new GiftSpec("minecraft:yellow_candle", 2, "🕯 Farolito de Diciembre", "Luz tradicional de Miscolandia")
				), "✨ Recibiste Buñuelos, Natilla y Farolitos por Diciembre Mágico.");
			}
			case "novena_aguinaldos" -> {
				String verse = NOVENA_VERSES.get((waveIndex - 1) % NOVENA_VERSES.size());
				TextUtil.broadcastBadge(server, "Novena", ChatFormatting.GOLD, verse, ChatFormatting.WHITE);
				if (waveIndex % 2 == 0) {
					TextUtil.spawnCelebrationFireworks(server, 3, new int[]{0xFFD700, 0xFFFFFF, 0x2E7D32, 0xE53935});
					SoundChoreographer.ringRealChurchBells(server);
				}
				buffAll(players, MobEffects.HERO_OF_THE_VILLAGE, 24, 0, MobEffects.LUCK, 24, 0, MobEffects.REGENERATION, 14);
				grantBundleOnce(players, List.of(
					new GiftSpec("minecraft:cookie", 2, "🍪 Buñuelo de la Novena", "Compartido tras los Gozos en Miscolandia"),
					new GiftSpec("minecraft:pumpkin_pie", 1, "🍮 Natilla de la Novena", "Aguinaldo dulce de Miscolandia"),
					new GiftSpec("minecraft:yellow_candle", 2, "🕯 Farolito de la Novena", "Enciende tu noche de diciembre")
				), "🕯️ Reparto de la Novena: Buñuelos, Natilla y Farolitos entregados.");
			}
			case "nochebuena_navidad" -> {
				TextUtil.playSoundAll(server, "minecraft:block.bell.use", 0.75f, 1.25f);
				TextUtil.spawnCelebrationFireworks(server, 3, new int[]{0xE53935, 0x2E7D32, 0xFFD700, 0xFFFFFF});
				buffAll(players, MobEffects.HERO_OF_THE_VILLAGE, 24, 0, MobEffects.LUCK, 24, 1, MobEffects.ABSORPTION, 24);
				grantBundleOnce(players, List.of(
					new GiftSpec("minecraft:cookie", 2, "🍪 Buñuelo de Nochebuena", "Brindis festivo de Navidad"),
					new GiftSpec("minecraft:pumpkin_pie", 1, "🍮 Natilla de Nochebuena", "Mesa navideña de Miscolandia"),
					new GiftSpec("minecraft:gold_nugget", 3, "✦ Moneda de Aguinaldo", "Recuerdo simbólico de Nochebuena (vanilla)")
				), "🎄 ¡Feliz Navidad! Recibiste tu paquete de Aguinaldos de Nochebuena.");
			}
			case "noche_velitas" -> {
				TextUtil.playSoundAll(server, "minecraft:block.amethyst_block.chime", 0.75f, 1.15f);
				TextUtil.broadcastActionBar(server, "🕯 Enciende tus deseos bajo el cielo iluminado de Miscolandia", ChatFormatting.YELLOW);
				buffAll(players, MobEffects.FIRE_RESISTANCE, 24, 0, MobEffects.LUCK, 24, 0, MobEffects.NIGHT_VISION, 24);
				grantBundleOnce(players, List.of(
					new GiftSpec("minecraft:yellow_candle", 4, "🕯 Velita de los Deseos", "Tradición del 7 de diciembre en Miscolandia")
				), "🕯 Recibiste 4 Velitas de los Deseos para encender tu noche.");
			}
			case "anio_nuevo" -> {
				TextUtil.playSoundAll(server, "minecraft:block.note_block.chime", 0.85f, 1.35f);
				TextUtil.spawnCelebrationFireworks(server, 4, new int[]{0xFFD700, 0x00FFFF, 0xFF55FF, 0x55FF55, 0xFFFFFF});
				buffAll(players, MobEffects.SPEED, 20, 0, MobEffects.JUMP_BOOST, 20, 0, MobEffects.LUCK, 24);
			}
			case "halloween_brujas" -> {
				burstAll(players, ParticleTypes.WITCH, 24, 5, 1.5, 5, 0.04, ParticleTypes.SOUL_FIRE_FLAME, 14);
				spawnEventHorde(players, era, List.of("zombie", "witch", "skeleton"), 1);
				onceMiniBoss(players, "zombie", "🎃 Señor de las Calabazas", ChatFormatting.GOLD, 1.4, 42.0 + era * 4.0, "minecraft:carved_pumpkin");
				grantBundleOnce(players, List.of(
					new GiftSpec("minecraft:cookie", 3, "🍬 Dulce o Truco", "Caramelo encantado de Halloween"),
					new GiftSpec("minecraft:pumpkin_pie", 1, "🥧 Tarta de Calabaza Embrujada", "Horneada en la noche de brujas")
				), "🎃 Recibiste tu bolsa de Dulce o Truco.");
			}
			case "amor_amistad" -> {
				TextUtil.spawnCelebrationFireworks(server, 2, new int[]{0xFF66AA, 0xFFD700, 0xFF99CC});
				burstAll(players, ParticleTypes.HEART, 16, 4, 2, 4, 0.02, ParticleTypes.CHERRY_LEAVES, 22);
				buffAll(players, MobEffects.REGENERATION, 16, 0, MobEffects.LUCK, 22, 0, MobEffects.SPEED, 16);
				grantBundleOnce(players, List.of(
					new GiftSpec("minecraft:cookie", 2, "💛 Detalle de Amigo Secreto", "Amor y Amistad en Miscolandia")
				), "💛 ¡Feliz Amor y Amistad! Recibiste tu detalle de Amigo Secreto.");
			}
			case "veinte_julio" -> {
				TextUtil.playSoundAll(server, "minecraft:block.bell.use", 0.7f, 1.15f);
				TextUtil.spawnCelebrationFireworks(server, 4, new int[]{0xFCD116, 0x003893, 0xCE1126});
				burstAll(players, ParticleTypes.WAX_ON, 16, 4, 1.5, 4, 0.03, ParticleTypes.END_ROD, 12);
				buffAll(players, MobEffects.SPEED, 20, 0, MobEffects.HERO_OF_THE_VILLAGE, 20, 0, MobEffects.LUCK, 20);
			}
			case "san_valentin" -> {
				burstAll(players, ParticleTypes.HEART, 18, 4, 2, 4, 0.02, ParticleTypes.CHERRY_LEAVES, 20);
				buffAll(players, MobEffects.REGENERATION, 16, 0, MobEffects.LUCK, 20, 0, null, 0);
				grantBundleOnce(players, List.of(
					new GiftSpec("minecraft:pumpkin_pie", 1, "🍰 Pastel de San Valentín", "Dulce obsequio festivo")
				), "💘 ¡Feliz San Valentín! Recibiste un pastel festivo.");
			}
			case "furia_pregonero" -> {
				spawnEventHorde(players, Math.max(2, era), List.of("zombie", "pillager", "skeleton"), 2);
				onceMiniBoss(players, "vindicator", "📢 El Pregonero Furioso", ChatFormatting.LIGHT_PURPLE, 1.3, 40.0, null);
			}
			default -> {}
		}
	}

	private void burstAll(List<ServerPlayer> players, SimpleParticleType primary, int countA, double sx, double sy, double sz, double spd, SimpleParticleType secondary, int countB) {
		for (ServerPlayer p : players) {
			p.level().sendParticles(primary, p.getX(), p.getY() + 1.4, p.getZ(), countA, sx, sy, sz, spd);
			if (secondary != null && countB > 0) {
				p.level().sendParticles(secondary, p.getX(), p.getY() + 1.4, p.getZ(), countB, sx, sy, sz, spd);
			}
		}
	}

	private void buffAll(List<ServerPlayer> players, Holder<MobEffect> e1, int s1, int a1, Holder<MobEffect> e2, int s2, int a2, Holder<MobEffect> e3, int s3) {
		for (ServerPlayer p : players) {
			if (e1 != null) p.addEffect(new MobEffectInstance(e1, s1 * 20, a1, false, true));
			if (e2 != null) p.addEffect(new MobEffectInstance(e2, s2 * 20, a2, false, true));
			if (e3 != null) p.addEffect(new MobEffectInstance(e3, s3 * 20, a2, false, true));
		}
	}

	private void onceMiniBoss(List<ServerPlayer> players, String mobId, String title, ChatFormatting color, double scale, double hp, String customHeadItemId) {
		if (bossSpawnedForCurrentEvent || players.isEmpty()) return;
		bossSpawnedForCurrentEvent = true;
		spawnMiniBoss(players.get(rng.nextInt(players.size())), mobId, title, color, scale, hp, customHeadItemId);
	}

	private void grantBundleOnce(List<ServerPlayer> players, List<GiftSpec> bundle, String message) {
		for (ServerPlayer p : players) {
			if (!giftedPlayers.add(p.getUUID())) continue;
			for (GiftSpec g : bundle) {
				Item item = BuiltInRegistries.ITEM.getOptional(Identifier.tryParse(g.itemId())).orElse(null);
				if (item == null) continue;
				ItemStack stack = new ItemStack(item, Math.max(1, g.count()));
				stack.set(DataComponents.CUSTOM_NAME, Component.literal(g.displayName()).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
				stack.set(DataComponents.LORE, new ItemLore(List.of(Component.literal(g.loreLine()).withStyle(ChatFormatting.GRAY))));
				if (!p.getInventory().add(stack)) {
					p.level().addFreshEntity(new ItemEntity(p.level(), p.getX(), p.getY() + 0.5, p.getZ(), stack));
				}
			}
			TextUtil.sendBadge(p, "Obsequio", ChatFormatting.GOLD, message, ChatFormatting.WHITE);
		}
	}

	private void spawnNovenaStar() {
		List<ServerPlayer> players = allOnlinePlayers();
		if (players.isEmpty()) return;
		ServerPlayer target = players.get(rng.nextInt(players.size()));
		this.starLevel = target.level();
		this.starX = target.getX() - 4.0;
		this.starY = target.getY() + 14.5;
		this.starZ = target.getZ() - 4.0;
		this.starDisplayUuid = null;
		this.bossBarNote = "Estrella X " + (int) Math.floor(starX) + ", Z " + (int) Math.floor(starZ);
	}

	private void spawnCaravan() {
		List<ServerPlayer> players = allOnlinePlayers();
		if (players.isEmpty()) return;
		ServerPlayer target = players.get(rng.nextInt(players.size()));
		ServerLevel lvl = target.level();
		int x = (int) Math.floor(target.getX()) + 12;
		int z = (int) Math.floor(target.getZ()) + 6;
		int y = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);

		EntityType<?> traderType = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.withDefaultNamespace("wandering_trader")).orElse(null);
		if (traderType != null && traderType.create(lvl, EntitySpawnReason.EVENT) instanceof WanderingTrader trader) {
			trader.setPos(x + 0.5, y, z + 0.5);
			trader.addTag(EVENT_TAG);
			trader.setCustomName(Component.literal("✦ Mercader de las Rutas Antiguas").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
			trader.setCustomNameVisible(true);
			trader.setDespawnDelay(5000);
			lvl.addFreshEntity(trader);
			bossBarNote = "X " + x + ", Z " + z;
			TextUtil.broadcastBadge(server, "Caravana", ChatFormatting.GOLD,
				"Un Mercader Ceremonial acampa cerca de X " + x + ", Y " + y + ", Z " + z + " (" + lvl.dimension().identifier().getPath() + ").", ChatFormatting.WHITE);
		}
		EntityType<?> llamaType = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.withDefaultNamespace("trader_llama")).orElse(null);
		if (llamaType != null) {
			for (int i = -1; i <= 1; i += 2) {
				if (llamaType.create(lvl, EntitySpawnReason.EVENT) instanceof Entity llama) {
					llama.setPos(x + 0.5 + i * 2, y, z + 1.5);
					llama.addTag(EVENT_TAG);
					lvl.addFreshEntity(llama);
				}
			}
		}
	}

	private void pulseNearestOre(ServerPlayer p) {
		ServerLevel lvl = p.level();
		BlockPos center = p.blockPosition();
		BlockPos found = null;
		double bestDist = Double.MAX_VALUE;
		for (int dx = -12; dx <= 12; dx += 2) {
			for (int dy = -6; dy <= 6; dy += 2) {
				for (int dz = -12; dz <= 12; dz += 2) {
					BlockPos bp = center.offset(dx, dy, dz);
					String bid = BuiltInRegistries.BLOCK.getKey(lvl.getBlockState(bp).getBlock()).getPath();
					if (bid.endsWith("_ore") || bid.equals("ancient_debris")) {
						double d2 = bp.distSqr(center);
						if (d2 < bestDist) { bestDist = d2; found = bp; }
					}
				}
			}
		}
		if (found != null) {
			double dx = (found.getX() + 0.5) - p.getX();
			double dy = (found.getY() + 0.5) - (p.getY() + 1.0);
			double dz = (found.getZ() + 0.5) - p.getZ();
			for (int s = 1; s <= 5; s++) {
				double f = s / 6.0;
				lvl.sendParticles(ParticleTypes.ELECTRIC_SPARK, p.getX() + dx * f, p.getY() + 1.0 + dy * f, p.getZ() + dz * f, 4, 0.15, 0.15, 0.15, 0.01);
			}
			lvl.sendParticles(ParticleTypes.WAX_ON, found.getX() + 0.5, found.getY() + 0.5, found.getZ() + 0.5, 10, 0.3, 0.3, 0.3, 0.02);
			p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.6f, 1.35f);
		}
	}

	private void spawnMiniBoss(ServerPlayer target, String mobId, String title, ChatFormatting color, double scale, double hp, String customHeadItemId) {
		ServerLevel lvl = target.level();
		if (!lvl.dimension().identifier().getPath().equals("overworld")) return;
		int sx = (int) Math.floor(target.getX()) + 12;
		int sz = (int) Math.floor(target.getZ()) - 10;
		int sy = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sx, sz);
		if (!lvl.getBlockState(new BlockPos(sx, sy - 1, sz)).isSolid()) return;

		EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.tryParse("minecraft:" + mobId)).orElse(null);
		if (type == null || !(type.create(lvl, EntitySpawnReason.EVENT) instanceof Mob boss)) return;
		boss.setPos(sx + 0.5, sy, sz + 0.5);
		boss.addTag(EVENT_TAG);
		boss.addTag(BOSS_TAG);
		boss.setCustomName(Component.literal(title).withStyle(color, ChatFormatting.BOLD));
		boss.setCustomNameVisible(true);
		boss.setGlowingTag(true);
		AttributeInstance maxHp = boss.getAttribute(Attributes.MAX_HEALTH);
		if (maxHp != null) maxHp.setBaseValue(hp);
		boss.setHealth((float) hp);
		AttributeInstance sc = boss.getAttribute(Attributes.SCALE);
		if (sc != null) sc.setBaseValue(scale);
		equipZeroDropGear(boss, mobId, 4);
		if (customHeadItemId != null) {
			setZeroDropItem(boss, EquipmentSlot.HEAD, customHeadItemId);
		}
		lvl.addFreshEntity(boss);
		TextUtil.broadcastBadge(server, "Jefe", color, "¡Apareció " + title + " cerca de " + target.getGameProfile().name() + "!", ChatFormatting.WHITE);
	}

	private void boostNearbyCrops(ServerPlayer p) {
		ServerLevel lvl = p.level();
		BlockPos center = p.blockPosition();
		for (int i = 0; i < 8; i++) {
			BlockPos bp = center.offset(rng.nextInt(13) - 6, rng.nextInt(5) - 2, rng.nextInt(13) - 6);
			BlockState bs = lvl.getBlockState(bp);
			if (bs.getBlock() instanceof CropBlock crop) {
				crop.growCrops(lvl, bp, bs);
				lvl.sendParticles(ParticleTypes.HAPPY_VILLAGER, bp.getX() + 0.5, bp.getY() + 0.5, bp.getZ() + 0.5, 4, 0.2, 0.2, 0.2, 0.01);
			}
		}
	}

	private void spawnVisualLightningNear(ServerPlayer p, int radius) {
		ServerLevel lvl = p.level();
		int x = (int) Math.floor(p.getX()) + rng.nextInt(radius * 2 + 1) - radius;
		int z = (int) Math.floor(p.getZ()) + rng.nextInt(radius * 2 + 1) - radius;
		int y = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
		EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.withDefaultNamespace("lightning_bolt")).orElse(null);
		if (type != null && type.create(lvl, EntitySpawnReason.EVENT) instanceof LightningBolt bolt) {
			bolt.setPos(x + 0.5, y, z + 0.5);
			bolt.setVisualOnly(true);
			lvl.addFreshEntity(bolt);
		}
	}

	private void spawnEventHorde(List<ServerPlayer> players, int era, List<String> mobPool, int perPlayerCount) {
		if (countAliveEventMobs() >= MAX_ALIVE_EVENT_MOBS) return;
		for (ServerPlayer p : players) {
			ServerLevel lvl = p.level();
			if (!lvl.dimension().identifier().getPath().equals("overworld")) continue;
			for (int i = 0; i < perPlayerCount; i++) {
				int[] spot = RING[(i + rng.nextInt(RING.length)) % RING.length];
				int sx = (int) Math.floor(p.getX()) + spot[0];
				int sz = (int) Math.floor(p.getZ()) + spot[1];
				int sy = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sx, sz);
				if (!lvl.getBlockState(new BlockPos(sx, sy - 1, sz)).isSolid()) continue;

				String mobId = mobPool.get(rng.nextInt(mobPool.size()));
				EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.tryParse("minecraft:" + mobId)).orElse(null);
				if (type == null || !(type.create(lvl, EntitySpawnReason.EVENT) instanceof Mob mob)) continue;
				mob.setPos(sx + 0.5, sy, sz + 0.5);
				mob.addTag(EVENT_TAG);
				equipZeroDropGear(mob, mobId, era);
				lvl.addFreshEntity(mob);
			}
		}
	}

	private void equipZeroDropGear(Mob mob, String mobId, int era) {
		setZeroDropItem(mob, EquipmentSlot.HEAD, era >= 3 ? "minecraft:iron_helmet" : "minecraft:chainmail_helmet");
		if (mobId.equals("skeleton") || mobId.equals("stray") || mobId.equals("bogged")) {
			setZeroDropItem(mob, EquipmentSlot.MAINHAND, "minecraft:bow");
		} else if (mobId.equals("pillager")) {
			setZeroDropItem(mob, EquipmentSlot.MAINHAND, "minecraft:crossbow");
		} else if (mobId.equals("vindicator")) {
			setZeroDropItem(mob, EquipmentSlot.MAINHAND, "minecraft:iron_axe");
		} else if (mobId.equals("zombie") || mobId.equals("husk") || mobId.equals("wither_skeleton")) {
			setZeroDropItem(mob, EquipmentSlot.MAINHAND, era >= 2 ? "minecraft:iron_sword" : "minecraft:stone_sword");
		}
		mob.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 300 * 20, 0, false, false));
	}

	private void setZeroDropItem(Mob mob, EquipmentSlot slot, String itemId) {
		Item item = BuiltInRegistries.ITEM.getOptional(Identifier.tryParse(itemId)).orElse(null);
		if (item == null) return;
		mob.setItemSlot(slot, new ItemStack(item));
		mob.setDropChance(slot, 0.0f);
	}

	private int countAliveEventMobs() {
		if (server == null) return 0;
		int count = 0;
		for (ServerLevel lvl : server.getAllLevels()) {
			for (Entity e : lvl.getAllEntities()) {
				if (e.entityTags().contains(EVENT_TAG)) count++;
			}
		}
		return count;
	}

	private void cleanupEventEntities() {
		if (server == null) return;
		for (ServerLevel lvl : server.getAllLevels()) {
			List<Entity> toRemove = new ArrayList<>();
			for (Entity e : lvl.getAllEntities()) {
				if (e.entityTags().contains(EVENT_TAG) && !(e instanceof ServerPlayer)) toRemove.add(e);
			}
			for (Entity e : toRemove) {
				if (e instanceof WanderingTrader) {
					lvl.sendParticles(ParticleTypes.PORTAL, e.getX(), e.getY() + 1.0, e.getZ(), 20, 0.4, 0.8, 0.4, 0.1);
				}
				e.discard();
			}
		}
	}

	private void syncBossBarPlayers() {
		if (server == null || bossBar == null) return;
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			if (!bossBar.getPlayers().contains(p)) bossBar.addPlayer(p);
		}
	}

	private List<ServerPlayer> allOnlinePlayers() {
		if (server == null) return List.of();
		return new ArrayList<>(server.getPlayerList().getPlayers());
	}

	private List<ServerPlayer> survivalPlayers() {
		List<ServerPlayer> out = new ArrayList<>();
		if (server == null) return out;
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			GameType gm = p.gameMode.getGameModeForPlayer();
			if (gm != GameType.CREATIVE && gm != GameType.SPECTATOR) out.add(p);
		}
		return out;
	}

	private int currentEraIndex() {
		JsonObject row = supa.fetchWorld(false);
		if (row == null || !row.has("state")) return 1;
		return supa.getCurrentEra(row.getAsJsonObject("state")).index();
	}

	public String statusText() {
		if (activeEvent != null) {
			long rem = Math.max(0L, (activeEndsAt - System.currentTimeMillis()) / 1000L);
			return "Evento activo: " + activeEvent.name() + " (quedan " + formatMmSs(rem) + ")";
		}
		long e1 = CATALOG.stream().filter(e -> !"manual".equals(e.phase()) && e.minEra() == 1).count();
		long e2 = CATALOG.stream().filter(e -> !"manual".equals(e.phase()) && e.minEra() == 2).count();
		long fm = CATALOG.stream().filter(e -> "manual".equals(e.phase())).count();
		return (cfg.eventsEnabled
			? "Sin evento activo ahora (clave cada " + cfg.eventSlotMinutes + "m, prob " + cfg.eventChancePct + "%, pausa " + cfg.eventMinGapMinutes + "m)"
			: "Eventos espontáneos pausados")
			+ " · Catálogo: " + CATALOG.size() + " (" + e1 + " Era 1 + " + e2 + " Era 2 + " + fm + " festivos manuales).";
	}

	private static String formatMmSs(long secs) {
		return (secs / 60) + ":" + String.format("%02d", secs % 60);
	}

	private static byte[] sha256(String s) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
		} catch (Exception e) {
			return new byte[]{0, 0, 0, 0};
		}
	}
}
