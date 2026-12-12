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
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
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

	private static final Set<String> MYTH_CROPS = Set.of(
		"wheat", "carrots", "potatoes", "beetroots", "sugar_cane", "melon", "pumpkin",
		"sweet_berry_bush", "short_grass", "tall_grass", "nether_wart", "cactus",
		"bee_nest", "beehive", "cocoa"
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
	private final Map<String, Long> roastCooldown = new ConcurrentHashMap<>();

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
		if (sp.isCreative() || sp.isSpectator()) return true;
		if (isTradeOpen()) return true;

		String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
		String nick = sp.getGameProfile().name();

		// MythStorm monopoly: crops, flowers, cactus, bees
		boolean isFlower = FLOWERS.contains(blockId);
		boolean isCactusFlower = "cactus_flower".equals(blockId);
		boolean isAgro = MYTH_CROPS.contains(blockId) || isFlower;
		if (isAgro && !cfg.isMyth(nick)) {
			String sub = isCactusFlower ? "cactus" : (isFlower ? "flores" : ("cactus".equals(blockId) ? "cactus" : ("bee_nest".equals(blockId) || "beehive".equals(blockId) ? "abejas" : blockId)));
			if (!isAllowed(nick, "agro", sub)) {
				deny(sp, "Agricultura / flores / abejas son monopolio de Nueva Alejandría (" + sub + "). Pide !permiso o abre !trato.");
				return false;
			}
		}
		return true;
	}

	private InteractionResult onUseBlock(Player player, Level level, InteractionHand hand, net.minecraft.world.phys.BlockHitResult hit) {
		if (level.isClientSide() || !cfg.enforcementEnabled || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
		if (sp.isCreative() || sp.isSpectator()) return InteractionResult.PASS;

		ItemStack stack = sp.getItemInHand(hand);
		String itemId = stack.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
		String blockId = BuiltInRegistries.BLOCK.getKey(level.getBlockState(hit.getBlockPos()).getBlock()).getPath();
		String nick = sp.getGameProfile().name();

		// Era IV gating for Nether portal ignition
		if ("obsidian".equals(blockId) && ("flint_and_steel".equals(itemId) || "fire_charge".equals(itemId))) {
			JsonObject row = supa.fetchWorld(false);
			if (row != null && row.has("state")) {
				SupabaseService.EraSummary era = supa.getCurrentEra(row.getAsJsonObject("state"));
				if (era.index() < 4) {
					deny(sp, "El portal del Nether está bloqueado hasta la ERA IV (están en " + era.code() + ").");
					return InteractionResult.FAIL;
				}
			}
		}

		if (isTradeOpen()) return InteractionResult.PASS;

		if (!cfg.isMyth(nick)) {
			if (MYTH_SEEDS.contains(itemId) && !isAllowed(nick, "agro", itemId)) {
				deny(sp, "Sembrar o manipular cultivos (" + itemId + ") requiere permiso agrícola de MythStorm.");
				return InteractionResult.FAIL;
			}
			if (("bee_nest".equals(blockId) || "beehive".equals(blockId)) && !isAllowed(nick, "agro", "abejas")) {
				deny(sp, "Colmenas y abejas son monopolio de Nueva Alejandría.");
				return InteractionResult.FAIL;
			}
		}
		return InteractionResult.PASS;
	}

	private InteractionResult onUseEntity(Player player, Level level, InteractionHand hand, Entity entity, net.minecraft.world.phys.EntityHitResult hit) {
		if (level.isClientSide() || !cfg.enforcementEnabled || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
		if (sp.isCreative() || sp.isSpectator() || isTradeOpen()) return InteractionResult.PASS;

		String nick = sp.getGameProfile().name();
		String eid = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath();

		// Villager trading: ERA I blocks villager trading until ERA II+ (or explicit permit)
		if (entity instanceof Villager) {
			JsonObject row = supa.fetchWorld(false);
			if (row != null && row.has("state")) {
				SupabaseService.EraSummary era = supa.getCurrentEra(row.getAsJsonObject("state"));
				if (era.index() < 1) {
					deny(sp, "Comerciar con aldeanos aún está cerrado en " + era.code() + ".");
					return InteractionResult.FAIL;
				}
			}
			if (!isAllowed(nick, "villagers", null) && eraBlocksVillagers(row)) {
				deny(sp, "Comercio con aldeanos cerrado en ERA I. Pide !permiso si es una excepción.");
				return InteractionResult.FAIL;
			}
		}

		// Animal breeding / livestock monopoly (Scadrial0523)
		if (SCAD_ANIMALS.contains(eid) && !cfg.isScad(nick) && !isAllowed(nick, "livestock", eid)) {
			ItemStack held = sp.getItemInHand(hand);
			if (!held.isEmpty() && entity instanceof Animal) {
				deny(sp, "Ganadería / cría (" + eid + ") es monopolio de Luthadel (Scadrial0523).");
				return InteractionResult.FAIL;
			}
		}
		return InteractionResult.PASS;
	}

	private InteractionResult onAttackEntity(Player player, Level level, InteractionHand hand, Entity target, net.minecraft.world.phys.EntityHitResult hit) {
		if (level.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
		if (sp.isCreative() || sp.isSpectator()) return InteractionResult.PASS;

		String nick = sp.getGameProfile().name();

		// Native PvP Guard
		if (target instanceof ServerPlayer victim && cfg.pvpGuardEnabled && !isDuelOpen()) {
			sp.level().playSound(null, sp.getX(), sp.getY(), sp.getZ(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 0.8f, 1.1f);
			deny(sp, "PvP OOC desactivado hacia " + victim.getGameProfile().name() + ". Escriban 'vamos a hacer un duelo' o usen /duelo.");
			return InteractionResult.FAIL;
		}

		if (!cfg.enforcementEnabled || isTradeOpen()) return InteractionResult.PASS;

		String eid = BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()).getPath();
		if (SCAD_ANIMALS.contains(eid) && !cfg.isScad(nick) && !isAllowed(nick, "livestock", eid)) {
			deny(sp, "Cazar o pescar (" + eid + ") pertenece al monopolio de Luthadel (Scadrial0523). Pide !permiso.");
			return InteractionResult.FAIL;
		}
		if ("bee".equals(eid) && !cfg.isMyth(nick) && !isAllowed(nick, "agro", "abejas")) {
			deny(sp, "Las abejas están protegidas bajo monopolio de Nueva Alejandría.");
			return InteractionResult.FAIL;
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
			deny(sp, "Pesca y cría avícola (" + itemId + ") son monopolio de Luthadel (Scadrial0523).");
			return InteractionResult.FAIL;
		}
		return InteractionResult.PASS;
	}

	private boolean eraBlocksVillagers(JsonObject row) {
		if (row == null || !row.has("state")) return false;
		return supa.getCurrentEra(row.getAsJsonObject("state")).index() < 2;
	}

	private void deny(ServerPlayer sp, String reason) {
		long now = System.currentTimeMillis();
		String key = sp.getGameProfile().name().toLowerCase();
		Long last = roastCooldown.get(key);
		if (last != null && (now - last) < 4000L) return;
		roastCooldown.put(key, now);

		TextUtil.sendBadge(sp, "Aduana", ChatFormatting.RED, reason, ChatFormatting.YELLOW);
		TextUtil.sendActionBar(sp, "⛔ Aduana: acción bloqueada (sin pérdida de progreso)", ChatFormatting.RED);
		sp.level().sendParticles(ParticleTypes.SMOKE, sp.getX(), sp.getY() + 1.0, sp.getZ(), 8, 0.3, 0.3, 0.3, 0.02);

		String entry = sp.getGameProfile().name() + ": " + reason;
		synchronized (this) {
			if (recentInfractions.size() >= 30) recentInfractions.remove(0);
			recentInfractions.add(entry);
		}
		supa.pushInfraction(entry);
		savePersisted();
	}

	public boolean isTradeOpen() {
		return System.currentTimeMillis() < tradeUntilMs;
	}

	public boolean isDuelOpen() {
		return System.currentTimeMillis() < duelUntilMs;
	}

	public void openTrade(int minutes) {
		tradeUntilMs = System.currentTimeMillis() + Math.max(1, minutes) * 60_000L;
	}

	public void closeTrade() {
		tradeUntilMs = 0L;
	}

	public void openDuel(int minutes) {
		duelUntilMs = System.currentTimeMillis() + Math.max(1, minutes) * 60_000L;
	}

	public void closeDuel() {
		duelUntilMs = 0L;
	}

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
				|| ("villagers".equals(category) && sc.startsWith("aldean"))) {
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
		return "Aduana Fabric: " + (cfg.enforcementEnabled ? "ACTIVA" : "PAUSADA")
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
