package com.miscolandia.enforcement;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.miscolandia.config.ModConfig;
import com.miscolandia.supabase.SupabaseService;
import com.miscolandia.util.TextUtil;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class CustomsEnforcer {
	public record Permit(String id, String granter, String target, String scope, String note, long createdAt, long expiresAt) {
		public boolean isExpired(long now) {
			return expiresAt > 0 && now > expiresAt;
		}
	}

	private static final long GRACE_WINDOW_MS = 10 * 60_000L;

	// Libre de friccion: quitar pasto (short_grass / tall_grass) nunca se bloquea al limpiar terreno.
	private static final Set<String> MYTH_CROPS = Set.of(
		"wheat", "carrots", "potatoes", "beetroots", "sugar_cane", "melon", "pumpkin",
		"sweet_berry_bush", "nether_wart", "cactus", "bee_nest", "beehive", "cocoa"
	);
	private static final Set<String> FLOWERS = Set.of(
		"dandelion", "golden_dandelion", "poppy", "blue_orchid", "allium", "azure_bluet",
		"red_tulip", "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy",
		"cornflower", "lily_of_the_valley", "wither_rose", "torchflower", "spore_blossom",
		"sunflower", "lilac", "rose_bush", "peony", "pitcher_plant", "pink_petals",
		"wildflowers", "cactus_flower", "open_eyeblossom", "closed_eyeblossom"
	);
	private static final Set<String> MYTH_SEEDS = Set.of(
		"wheat_seeds", "beetroot_seeds", "pumpkin_seeds", "melon_seeds", "sweet_berries", "cactus"
	);
	private static final Set<String> SCAD_ANIMALS = Set.of(
		"cow", "pig", "sheep", "chicken", "rabbit", "mooshroom", "squid", "glow_squid", "cod", "salmon"
	);
	private static final Set<String> SCAD_ITEMS = Set.of(
		"fishing_rod", "egg", "brown_egg", "blue_egg"
	);

	private final ModConfig cfg;
	private final SupabaseService supa;
	private final List<Permit> permits = new ArrayList<>();
	private final List<Permit> prohibitions = new ArrayList<>();
	private final List<String> recentInfractions = new ArrayList<>();
	private final Map<String, Long> noticeCooldown = new ConcurrentHashMap<>();
	private final Map<String, Long> graceWarned = new ConcurrentHashMap<>();

	private volatile long tradeUntilMs = 0L;
	private volatile long duelUntilMs = 0L;

	public CustomsEnforcer(ModConfig cfg, SupabaseService supa) {
		this.cfg = cfg;
		this.supa = supa;
		loadPersisted();
	}

	public void registerHooks() {
		PlayerBlockBreakEvents.BEFORE.register(this::onBlockBreak);
		UseBlockCallback.EVENT.register(this::onUseBlock);
		UseEntityCallback.EVENT.register(this::onUseEntity);
		AttackEntityCallback.EVENT.register(this::onAttackEntity);
		UseItemCallback.EVENT.register(this::onUseItem);
	}

	private boolean onBlockBreak(Level level, Player player, BlockPos pos, BlockState state, Object blockEntity) {
		if (level.isClientSide() || !cfg.enforcementEnabled || !(player instanceof ServerPlayer sp)) return true;
		if (sp.isCreative() || sp.isSpectator() || isTradeOpen()) return true;

		String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
		String nick = sp.getGameProfile().name();

		boolean isFlower = FLOWERS.contains(blockId);
		boolean isCactusFlower = "cactus_flower".equals(blockId);
		boolean isAgro = MYTH_CROPS.contains(blockId) || isFlower;
		if (isAgro && !cfg.isMyth(nick)) {
			String sub = isCactusFlower ? "cactus" : (isFlower ? "flores" : ("cactus".equals(blockId) ? "cactus" : ("bee_nest".equals(blockId) || "beehive".equals(blockId) ? "abejas" : blockId)));
			if (!isAllowed(nick, "agro", sub)) {
				return handleMonopolyCheck(sp, "agro", sub, "Agricultura/flores/abejas son monopolio de Nueva Alejandría (" + sub + ").");
			}
		}

		// Regla 4 del Pacto: si el otro Estado auditó una granja automática (hierro, oro, madera...)
		JsonObject row = supa.fetchWorld(false);
		if (row != null && row.has("state")) {
			Set<String> locks = supa.getBlockedFarmProducts(row.getAsJsonObject("state"), nick);
			if (!locks.isEmpty()) {
				String matched = matchFarmProduct(blockId, locks);
				if (matched != null && !isAllowed(nick, "farm", matched)) {
					return handleMonopolyCheck(sp, "farm", matched, "Ya existe granja auditada de " + matched + " (compra en tienda o pide !permiso).");
				}
			}
		}
		return true;
	}

	private String matchFarmProduct(String blockId, Set<String> locks) {
		if (blockId.contains("iron_ore")) {
			if (locks.stream().anyMatch(p -> p.contains("hierro") || p.contains("iron"))) return "hierro";
		} else if (blockId.contains("gold_ore")) {
			if (locks.stream().anyMatch(p -> p.contains("oro") || p.contains("gold"))) return "oro";
		} else if (blockId.endsWith("_log") || blockId.endsWith("_stem")) {
			if (locks.stream().anyMatch(p -> p.contains("madera") || p.contains("wood") || p.contains("tronco"))) return "madera";
		}
		return null;
	}

	private InteractionResult onUseBlock(Player player, Level level, InteractionHand hand, net.minecraft.world.phys.BlockHitResult hit) {
		if (level.isClientSide() || !cfg.enforcementEnabled || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
		if (sp.isCreative() || sp.isSpectator()) return InteractionResult.PASS;

		ItemStack stack = sp.getItemInHand(hand);
		String itemId = stack.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
		String blockId = BuiltInRegistries.BLOCK.getKey(level.getBlockState(hit.getBlockPos()).getBlock()).getPath();
		String nick = sp.getGameProfile().name();

		// Bloqueos de Era informativos
		JsonObject row = supa.fetchWorld(false);
		int eraIdx = row != null && row.has("state") ? supa.getCurrentEra(row.getAsJsonObject("state")).index() : 1;
		String eraCode = row != null && row.has("state") ? supa.getCurrentEra(row.getAsJsonObject("state")).code() : "ERA I";

		if ("obsidian".equals(blockId) && ("flint_and_steel".equals(itemId) || "fire_charge".equals(itemId)) && eraIdx < 4) {
			hardBlock(sp, "El portal del Nether se desbloquea en ERA IV (están en " + eraCode + ").", false);
			return InteractionResult.FAIL;
		}
		if ("end_portal_frame".equals(blockId) && "ender_eye".equals(itemId) && eraIdx < 11) {
			hardBlock(sp, "El Portal del End se desbloquea en ERA XI (están en " + eraCode + ").", false);
			return InteractionResult.FAIL;
		}

		if (isTradeOpen()) return InteractionResult.PASS;

		if (!cfg.isMyth(nick)) {
			if (MYTH_SEEDS.contains(itemId) && !isAllowed(nick, "agro", itemId)) {
				boolean ok = handleMonopolyCheck(sp, "agro", itemId, "Sembrar cultivos (" + itemId + ") pertenece a Nueva Alejandría.");
				return ok ? InteractionResult.PASS : InteractionResult.FAIL;
			}
			if (("bee_nest".equals(blockId) || "beehive".equals(blockId)) && !isAllowed(nick, "agro", "abejas")) {
				boolean ok = handleMonopolyCheck(sp, "agro", "abejas", "Colmenas y abejas son monopolio de Nueva Alejandría.");
				return ok ? InteractionResult.PASS : InteractionResult.FAIL;
			}
		}
		return InteractionResult.PASS;
	}

	private InteractionResult onUseEntity(Player player, Level level, InteractionHand hand, Entity entity, net.minecraft.world.phys.EntityHitResult hit) {
		if (level.isClientSide() || !cfg.enforcementEnabled || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
		if (sp.isCreative() || sp.isSpectator() || isTradeOpen()) return InteractionResult.PASS;

		String nick = sp.getGameProfile().name();
		String eid = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath();

		if (entity instanceof Villager) {
			JsonObject row = supa.fetchWorld(false);
			int eraIdx = row != null && row.has("state") ? supa.getCurrentEra(row.getAsJsonObject("state")).index() : 1;
			if (eraIdx < 2 && !isAllowed(nick, "villagers", null)) {
				hardBlock(sp, "Comerciar con aldeanos se habilita en ERA II (pide !permiso aldeanos si es excepción).", false);
				return InteractionResult.FAIL;
			}
		}

		if (SCAD_ANIMALS.contains(eid) && !cfg.isScad(nick) && !isAllowed(nick, "livestock", eid)) {
			ItemStack held = sp.getItemInHand(hand);
			if (!held.isEmpty() && entity instanceof Animal) {
				boolean ok = handleMonopolyCheck(sp, "livestock", eid, "Cría/ganadería (" + eid + ") pertenece a Luthadel.");
				return ok ? InteractionResult.PASS : InteractionResult.FAIL;
			}
		}
		return InteractionResult.PASS;
	}

	private InteractionResult onAttackEntity(Player player, Level level, InteractionHand hand, Entity target, net.minecraft.world.phys.EntityHitResult hit) {
		if (level.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
		if (sp.isCreative() || sp.isSpectator()) return InteractionResult.PASS;

		String nick = sp.getGameProfile().name();

		if (target instanceof ServerPlayer victim && cfg.pvpGuardEnabled && !isDuelOpen()) {
			sp.level().playSound(null, sp.getX(), sp.getY(), sp.getZ(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 0.7f, 1.15f);
			long now = System.currentTimeMillis();
			String k = nick.toLowerCase() + "|pvp";
			if (now - noticeCooldown.getOrDefault(k, 0L) >= 4000L) {
				noticeCooldown.put(k, now);
				sp.sendSystemMessage(Component.empty()
					.append(TextUtil.badge("Aduana", ChatFormatting.RED))
					.append(Component.literal("PvP OOC protegido hacia " + victim.getGameProfile().name() + ". ").withStyle(ChatFormatting.YELLOW))
					.append(TextUtil.clickableButton("⚔ Habilitar /duelo 10m", ChatFormatting.AQUA, "/duelo 10", "Clic para abrir duelo consensuado 10 minutos")));
				TextUtil.sendActionBar(sp, "🛡 PvP protegido — usa /duelo para combatir", ChatFormatting.GOLD);
			}
			return InteractionResult.FAIL;
		}

		if (!cfg.enforcementEnabled || isTradeOpen()) return InteractionResult.PASS;

		String eid = BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()).getPath();
		if (SCAD_ANIMALS.contains(eid) && !cfg.isScad(nick) && !isAllowed(nick, "livestock", eid)) {
			boolean ok = handleMonopolyCheck(sp, "livestock", eid, "Cazar/pescar (" + eid + ") pertenece a Luthadel (Scadrial0523).");
			return ok ? InteractionResult.PASS : InteractionResult.FAIL;
		}
		if ("bee".equals(eid) && !cfg.isMyth(nick) && !isAllowed(nick, "agro", "abejas")) {
			boolean ok = handleMonopolyCheck(sp, "agro", "abejas", "Las abejas están protegidas bajo monopolio de Nueva Alejandría.");
			return ok ? InteractionResult.PASS : InteractionResult.FAIL;
		}
		return InteractionResult.PASS;
	}

	private InteractionResult onUseItem(Player player, Level level, InteractionHand hand) {
		if (level.isClientSide() || !cfg.enforcementEnabled || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
		if (sp.isCreative() || sp.isSpectator() || isTradeOpen()) return InteractionResult.PASS;

		ItemStack stack = sp.getItemInHand(hand);
		String itemId = stack.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
		String nick = sp.getGameProfile().name();

		if (SCAD_ITEMS.contains(itemId) && !cfg.isScad(nick) && !isAllowed(nick, "livestock", "fishing_rod".equals(itemId) ? "pesca" : "gallinas")) {
			boolean ok = handleMonopolyCheck(sp, "livestock", itemId, "Pesca y huevos (" + itemId + ") son monopolio de Luthadel.");
			return ok ? InteractionResult.PASS : InteractionResult.FAIL;
		}
		return InteractionResult.PASS;
	}

	/**
	 * Tolerancia cooperativa: si MythStorm y Scadrial0523 estan juntos (<12 bloques) en la misma dimension,
	 * asumimos intercambio o colaboracion sin molestarlos.
	 */
	private boolean areFoundersTogether(ServerPlayer sp) {
		String nick = sp.getGameProfile().name();
		if (!cfg.isFounder(nick)) return false;
		MinecraftServer srv = sp.level().getServer();
		if (srv == null) return false;
		for (ServerPlayer other : srv.getPlayerList().getPlayers()) {
			if (other == sp) continue;
			if (cfg.isFounder(other.getGameProfile().name())
				&& other.level() == sp.level()
				&& other.distanceToSqr(sp) <= 144.0) {
				return true;
			}
		}
		return false;
	}

	private boolean handleMonopolyCheck(ServerPlayer sp, String category, String sub, String reason) {
		if (areFoundersTogether(sp)) return true;

		String mode = cfg.moderationMode == null ? "equilibrado" : cfg.moderationMode.toLowerCase();
		String nick = sp.getGameProfile().name();
		long now = System.currentTimeMillis();

		if ("suave".equals(mode)) {
			sendGentleWarning(sp, nick + "|suave|" + category, reason, false);
			return true;
		}

		if ("equilibrado".equals(mode)) {
			String gKey = nick.toLowerCase() + "|" + category + "|" + sub;
			Long prev = graceWarned.get(gKey);
			if (prev == null || (now - prev) > GRACE_WINDOW_MS) {
				graceWarned.put(gKey, now);
				sendGentleWarning(sp, nick + "|grace|" + category,
					reason + " (Aviso 1/2: si repites sin permiso, la Aduana lo detendrá).", true);
				return true;
			}
		}

		hardBlock(sp, reason, true);
		return false;
	}

	private void sendGentleWarning(ServerPlayer sp, String throttleKey, String reason, boolean withSound) {
		long now = System.currentTimeMillis();
		if (now - noticeCooldown.getOrDefault(throttleKey, 0L) < 8000L) return;
		noticeCooldown.put(throttleKey, now);

		TextUtil.sendActionBar(sp, "⚠ Aduana: " + TextUtil.truncate(reason, 65), ChatFormatting.GOLD);
		if (withSound) {
			sp.level().playSound(null, sp.getX(), sp.getY(), sp.getZ(), SoundEvents.NOTE_BLOCK_CHIME, SoundSource.PLAYERS, 0.5f, 0.9f);
		}
		sp.sendSystemMessage(Component.empty()
			.append(TextUtil.badge("Aduana", ChatFormatting.GOLD))
			.append(Component.literal(reason + " ").withStyle(ChatFormatting.YELLOW))
			.append(TextUtil.clickableButton("⚖ Trato 5m", ChatFormatting.GREEN, "/trato 5", "Abrir ventana de intercambio 5 minutos"))
			.append(Component.literal(" "))
			.append(TextUtil.clickableButton("📋 Permisos", ChatFormatting.AQUA, "/permiso lista", "Consultar permisos activos")));
	}

	private void hardBlock(ServerPlayer sp, String reason, boolean logInfraction) {
		long now = System.currentTimeMillis();
		String nick = sp.getGameProfile().name();
		String k = nick.toLowerCase() + "|hard";
		if (now - noticeCooldown.getOrDefault(k, 0L) >= 3500L) {
			noticeCooldown.put(k, now);
			sp.sendSystemMessage(Component.empty()
				.append(TextUtil.badge("Aduana", ChatFormatting.RED))
				.append(Component.literal(reason + " ").withStyle(ChatFormatting.YELLOW))
				.append(TextUtil.clickableButton("⚖ Abrir /trato 5m", ChatFormatting.GREEN, "/trato 5", "Clic para abrir ventana de trato libre 5m")));
			TextUtil.sendActionBar(sp, "⛔ Aduana: bloqueado · usa /trato o pide !permiso", ChatFormatting.RED);
			sp.level().sendParticles(ParticleTypes.SMOKE, sp.getX(), sp.getY() + 1.0, sp.getZ(), 8, 0.3, 0.3, 0.3, 0.02);
		}
		if (logInfraction) {
			String entry = nick + ": " + reason;
			synchronized (this) {
				if (recentInfractions.size() >= 30) recentInfractions.remove(0);
				recentInfractions.add(entry);
			}
			supa.pushInfraction(entry);
			savePersisted();
		}
	}

	public boolean isTradeOpen() { return System.currentTimeMillis() < tradeUntilMs; }
	public boolean isDuelOpen() { return System.currentTimeMillis() < duelUntilMs; }
	public void openTrade(int minutes) { tradeUntilMs = System.currentTimeMillis() + Math.max(1, minutes) * 60_000L; }
	public void closeTrade() { tradeUntilMs = 0L; }
	public void openDuel(int minutes) { duelUntilMs = System.currentTimeMillis() + Math.max(1, minutes) * 60_000L; }
	public void closeDuel() { duelUntilMs = 0L; }

	public synchronized void grantPermit(String granter, String target, String scope, int minutes, String note) {
		long now = System.currentTimeMillis();
		long exp = minutes > 0 ? now + minutes * 60_000L : 0L;
		permits.removeIf(p -> p.target().equalsIgnoreCase(target) && p.scope().equalsIgnoreCase(scope));
		permits.add(new Permit("p-" + now, granter, target, scope, note == null ? "" : note, now, exp));
		savePersisted();
	}

	public synchronized void addProhibition(String granter, String target, String scope, int minutes, String note) {
		long now = System.currentTimeMillis();
		long exp = minutes > 0 ? now + minutes * 60_000L : 0L;
		prohibitions.removeIf(p -> p.target().equalsIgnoreCase(target) && p.scope().equalsIgnoreCase(scope));
		prohibitions.add(new Permit("x-" + now, granter, target, scope, note == null ? "" : note, now, exp));
		savePersisted();
	}

	public synchronized boolean revokePermit(String target, String scope) {
		boolean a = permits.removeIf(p -> p.target().equalsIgnoreCase(target) && (scope == null || scope.isBlank() || p.scope().equalsIgnoreCase(scope)));
		boolean b = prohibitions.removeIf(p -> p.target().equalsIgnoreCase(target) && (scope == null || scope.isBlank() || p.scope().equalsIgnoreCase(scope)));
		if (a || b) savePersisted();
		return a || b;
	}

	public synchronized boolean isAllowed(String nick, String category, String detail) {
		long now = System.currentTimeMillis();
		permits.removeIf(p -> p.isExpired(now));
		prohibitions.removeIf(p -> p.isExpired(now));

		String d = TextUtil.normalize(detail);
		for (Permit x : prohibitions) {
			if (!x.target().equalsIgnoreCase(nick)) continue;
			String sc = TextUtil.normalize(x.scope());
			if (sc.equals("all") || sc.equals(category) || (!d.isBlank() && sc.equals(d))) return false;
		}
		for (Permit p : permits) {
			if (!p.target().equalsIgnoreCase(nick)) continue;
			String sc = TextUtil.normalize(p.scope());
			if (sc.equals("all") || sc.equals(category) || (!d.isBlank() && sc.equals(d))
				|| ("agro".equals(category) && Set.of("semillas", "flores", "cactus", "abejas", "cultivos").contains(sc))
				|| ("livestock".equals(category) && Set.of("ganado", "pesca", "animales").contains(sc))
				|| ("villagers".equals(category) && sc.startsWith("aldean"))
				|| ("farm".equals(category) && Set.of("granjas", "hierro", "oro", "madera").contains(sc))) {
				return true;
			}
		}
		return false;
	}

	public synchronized List<Permit> listPermits(String nickFilter) {
		long now = System.currentTimeMillis();
		permits.removeIf(p -> p.isExpired(now));
		return permits.stream()
			.filter(p -> nickFilter == null || nickFilter.isBlank() || p.target().equalsIgnoreCase(nickFilter))
			.toList();
	}

	public synchronized List<String> getRecentInfractions(String nickFilter, int max) {
		return recentInfractions.stream()
			.filter(line -> nickFilter == null || nickFilter.isBlank() || line.toLowerCase().startsWith(nickFilter.toLowerCase() + ":"))
			.limit(max)
			.toList();
	}

	public String statusSummary(MinecraftServer server) {
		long now = System.currentTimeMillis();
		long tradeLeft = isTradeOpen() ? Math.max(1, (tradeUntilMs - now) / 60_000L) : 0;
		long duelLeft = isDuelOpen() ? Math.max(1, (duelUntilMs - now) / 60_000L) : 0;
		return "Aduana Fabric (" + cfg.moderationMode + "): " + (cfg.enforcementEnabled ? "ACTIVA" : "PAUSADA")
			+ " | PvP: " + (duelLeft > 0 ? "Duelo (" + duelLeft + "m)" : (cfg.pvpGuardEnabled ? "Protegido" : "Libre"))
			+ " | Trato libre: " + (tradeLeft > 0 ? tradeLeft + "m" : "no");
	}

	private void loadPersisted() {
		JsonObject obj = cfg.readStateJson("permits.json");
		readPermits(obj.getAsJsonArray("permits"), permits);
		readPermits(obj.getAsJsonArray("prohibitions"), prohibitions);
		JsonObject inf = cfg.readStateJson("infractions.json");
		if (inf.has("items") && inf.get("items").isJsonArray()) {
			for (JsonElement el : inf.getAsJsonArray("items")) {
				if (el.isJsonPrimitive()) recentInfractions.add(el.getAsString());
			}
		}
	}

	private static void readPermits(JsonArray arr, List<Permit> dest) {
		if (arr == null) return;
		long now = System.currentTimeMillis();
		for (JsonElement el : arr) {
			if (!el.isJsonObject()) continue;
			JsonObject o = el.getAsJsonObject();
			Permit p = new Permit(
				o.has("id") ? o.get("id").getAsString() : "",
				o.has("granter") ? o.get("granter").getAsString() : "",
				o.has("target") ? o.get("target").getAsString() : "",
				o.has("scope") ? o.get("scope").getAsString() : "",
				o.has("note") ? o.get("note").getAsString() : "",
				o.has("createdAt") ? o.get("createdAt").getAsLong() : now,
				o.has("expiresAt") ? o.get("expiresAt").getAsLong() : 0L
			);
			if (!p.isExpired(now)) dest.add(p);
		}
	}

	private void savePersisted() {
		JsonObject obj = new JsonObject();
		obj.add("permits", ModConfig.GSON.toJsonTree(permits));
		obj.add("prohibitions", ModConfig.GSON.toJsonTree(prohibitions));
		cfg.writeStateJson("permits.json", obj);

		JsonObject inf = new JsonObject();
		inf.add("items", ModConfig.GSON.toJsonTree(recentInfractions));
		cfg.writeStateJson("infractions.json", inf);
	}
}
