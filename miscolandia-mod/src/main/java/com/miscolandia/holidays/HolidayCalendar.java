package com.miscolandia.holidays;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.miscolandia.supabase.SupabaseService;
import com.miscolandia.util.TextUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class HolidayCalendar {
	public record RewardItem(String id, int count) {}
	public record RewardFx(String effectId, int seconds, int amplifier) {}
	public record Holiday(
		String id,
		String name,
		String emoji,
		int startMonth,
		int startDay,
		int endMonth,
		int endDay,
		String dateLabel,
		String rewardLabel,
		List<String> taskIds,
		List<RewardItem> items,
		List<RewardFx> fx
	) {
		public boolean isInRange(int m, int d) {
			int md = m * 100 + d;
			int startMd = startMonth * 100 + startDay;
			int endMd = endMonth * 100 + endDay;
			return startMd <= endMd ? (md >= startMd && md <= endMd) : (md >= startMd || md <= endMd);
		}

		public int seasonYearFor(LocalDate today) {
			int md = today.getMonthValue() * 100 + today.getDayOfMonth();
			int startMd = startMonth * 100 + startDay;
			int endMd = endMonth * 100 + endDay;
			if (startMd > endMd && md <= endMd) return today.getYear() - 1;
			return today.getYear();
		}

		public long daysUntil(LocalDate today) {
			if (isInRange(today.getMonthValue(), today.getDayOfMonth())) return 0;
			LocalDate target = LocalDate.of(today.getYear(), startMonth, startDay);
			if (target.isBefore(today)) target = target.plusYears(1);
			return ChronoUnit.DAYS.between(today, target);
		}
	}

	public static final List<Holiday> HOLIDAYS = List.of(
		new Holiday("san_valentin", "Día de San Valentín", "💘", 2, 13, 2, 16, "13 – 16 feb",
			"3 rosas wither o amapolas, 1 pastel, 4 flechas y 2 frascos de miel",
			List.of("h-sv-1", "h-sv-2"),
			List.of(new RewardItem("minecraft:poppy", 3), new RewardItem("minecraft:cake", 1), new RewardItem("minecraft:arrow", 4), new RewardItem("minecraft:honey_bottle", 2)),
			List.of(new RewardFx("regeneration", 120, 0), new RewardFx("luck", 240, 0))
		),
		new Holiday("tierra", "Día de la Tierra y las Abejas", "🌱", 4, 21, 4, 24, "21 – 24 abr",
			"4 retoños de roble pálido, 6 polvos de hueso, 2 panales y 1 cubeta de agua",
			List.of("h-tr-1", "h-tr-2"),
			List.of(new RewardItem("minecraft:oak_sapling", 4), new RewardItem("minecraft:bone_meal", 6), new RewardItem("minecraft:honeycomb", 2), new RewardItem("minecraft:water_bucket", 1)),
			List.of(new RewardFx("haste", 180, 0), new RewardFx("saturation", 10, 0))
		),
		new Holiday("independencia", "Independencia · 20 de Julio", "🇨🇴", 7, 19, 7, 21, "19 – 21 jul",
			"6 fuegos artificiales tricolores, 1 reloj dorado y 4 panes",
			List.of("h-ind-1", "h-ind-2"),
			List.of(new RewardItem("minecraft:firework_rocket", 6), new RewardItem("minecraft:clock", 1), new RewardItem("minecraft:bread", 4)),
			List.of(new RewardFx("speed", 180, 0), new RewardFx("hero_of_the_village", 180, 0))
		),
		new Holiday("amor_amistad", "Amor y Amistad (Colombia)", "💛", 9, 17, 9, 21, "17 – 21 sep",
			"4 galletas de cacao, 2 lingotes de oro y 3 flores doradas",
			List.of("h-aa-1", "h-aa-2"),
			List.of(new RewardItem("minecraft:cookie", 4), new RewardItem("minecraft:gold_ingot", 2), new RewardItem("minecraft:sunflower", 3)),
			List.of(new RewardFx("regeneration", 120, 0), new RewardFx("luck", 300, 0))
		),
		new Holiday("halloween", "Halloween y Noche de Brujas", "🎃", 10, 29, 11, 2, "29 oct – 2 nov",
			"2 calabazas iluminadas, 1 poción nocturna, 3 panes de calabaza y 4 antorchas",
			List.of("h-hw-1", "h-hw-2"),
			List.of(new RewardItem("minecraft:jack_o_lantern", 2), new RewardItem("minecraft:pumpkin_pie", 3), new RewardItem("minecraft:soul_torch", 4), new RewardItem("minecraft:ender_pearl", 1)),
			List.of(new RewardFx("night_vision", 300, 0), new RewardFx("speed", 180, 0))
		),
		new Holiday("velitas", "Noche de las Velitas", "🕯️", 12, 5, 12, 9, "5 – 9 dic",
			"12 velas festivas, 2 linternas, 1 mechero y 4 buñuelos (pan dulce)",
			List.of("h-vl-1", "h-vl-2"),
			List.of(new RewardItem("minecraft:candle", 6), new RewardItem("minecraft:yellow_candle", 6), new RewardItem("minecraft:lantern", 2), new RewardItem("minecraft:flint_and_steel", 1), new RewardItem("minecraft:pumpkin_pie", 2)),
			List.of(new RewardFx("fire_resistance", 240, 0), new RewardFx("luck", 300, 0))
		),
		new Holiday("navidad", "Navidad y Aguinaldos", "🎄", 12, 22, 12, 26, "22 – 26 dic",
			"2 esmeraldas, 8 polvo de glowstone, 6 velas verdes y 4 cohetes",
			List.of("h-nv-1", "h-nv-2"),
			List.of(new RewardItem("minecraft:emerald", 2), new RewardItem("minecraft:glowstone_dust", 8), new RewardItem("minecraft:green_candle", 6), new RewardItem("minecraft:firework_rocket", 4)),
			List.of(new RewardFx("hero_of_the_village", 300, 0))
		),
		new Holiday("anio_nuevo", "Año Nuevo y Quema del Viejo", "🎆", 12, 28, 1, 2, "28 dic – 2 ene",
			"8 fuegos artificiales, 1 campana ceremonial y 5 frascos de XP",
			List.of("h-ny-1", "h-ny-2"),
			List.of(new RewardItem("minecraft:firework_rocket", 8), new RewardItem("minecraft:bell", 1), new RewardItem("minecraft:experience_bottle", 5)),
			List.of(new RewardFx("speed", 180, 0), new RewardFx("luck", 300, 0))
		)
	);

	public static LocalDate colombiaToday() {
		return Instant.now().atOffset(ZoneOffset.ofHours(-5)).toLocalDate();
	}

	public static List<Holiday> activeNow() {
		LocalDate today = colombiaToday();
		List<Holiday> res = new ArrayList<>();
		for (Holiday h : HOLIDAYS) {
			if (h.isInRange(today.getMonthValue(), today.getDayOfMonth())) res.add(h);
		}
		return res;
	}

	public static Holiday nextUpcoming() {
		LocalDate today = colombiaToday();
		return HOLIDAYS.stream()
			.filter(h -> !h.isInRange(today.getMonthValue(), today.getDayOfMonth()))
			.min(Comparator.comparingLong(h -> h.daysUntil(today)))
			.orElse(null);
	}

	public static JsonObject liveSummary() {
		LocalDate today = colombiaToday();
		List<Holiday> act = activeNow();
		Holiday target = act.isEmpty() ? nextUpcoming() : act.get(0);
		if (target == null) return null;
		JsonObject o = new JsonObject();
		o.addProperty("id", target.id());
		o.addProperty("name", target.name());
		o.addProperty("emoji", target.emoji());
		o.addProperty("active", !act.isEmpty());
		o.addProperty("daysLeft", target.daysUntil(today));
		o.addProperty("dateLabel", target.dateLabel());
		return o;
	}

	public static void handleFiestaCommand(ServerPlayer player, SupabaseService supa) {
		List<Holiday> act = activeNow();
		LocalDate today = colombiaToday();
		if (act.isEmpty()) {
			Holiday up = nextUpcoming();
			if (up == null) {
				TextUtil.sendBadge(player, "Festividades", ChatFormatting.GOLD, "No hay festividades registradas.", ChatFormatting.GRAY);
			} else {
				TextUtil.sendBadge(player, "Festividades", ChatFormatting.GOLD,
					"Hoy no hay festividad activa. Próxima: " + up.emoji() + " " + up.name() + " (" + up.dateLabel() + ", en " + up.daysUntil(today) + " día(s)).",
					ChatFormatting.WHITE);
			}
			return;
		}

		JsonObject worldRow = supa.fetchWorld(false);
		JsonObject state = worldRow != null && worldRow.has("state") && worldRow.get("state").isJsonObject()
			? worldRow.getAsJsonObject("state")
			: new JsonObject();
		String pid = supa.resolvePlayerPid(player.getGameProfile().name(), state);
		if (pid == null) {
			TextUtil.sendBadge(player, "Festividades", ChatFormatting.GOLD,
				"Tu usuario aún no figura en el censo de la web (Lore → Soy / Invitados).", ChatFormatting.YELLOW);
			return;
		}

		for (Holiday h : act) {
			int sy = h.seasonYearFor(today);
			String yearKey = String.valueOf(sy);
			JsonObject hols = state.has("holidays") && state.get("holidays").isJsonObject() ? state.getAsJsonObject("holidays") : new JsonObject();
			JsonObject yObj = hols.has(yearKey) && hols.get(yearKey).isJsonObject() ? hols.getAsJsonObject(yearKey) : new JsonObject();
			JsonObject hObj = yObj.has(h.id()) && yObj.get(h.id()).isJsonObject() ? yObj.getAsJsonObject(h.id()) : new JsonObject();

			int doneCount = 0;
			for (String tid : h.taskIds()) {
				if (hObj.has(tid) && hObj.get(tid).isJsonObject() && hObj.getAsJsonObject(tid).has(pid) && hObj.getAsJsonObject(tid).get(pid).getAsBoolean()) {
					doneCount++;
				}
			}
			boolean alreadyClaimed = hObj.has("claimed") && hObj.get("claimed").isJsonObject()
				&& hObj.getAsJsonObject("claimed").has(pid) && hObj.getAsJsonObject("claimed").get(pid).getAsBoolean();

			if (doneCount < h.taskIds().size()) {
				TextUtil.sendBadge(player, "Festividad", ChatFormatting.LIGHT_PURPLE,
					h.emoji() + " " + h.name() + " (" + h.dateLabel() + "): llevas " + doneCount + "/" + h.taskIds().size()
						+ " misiones en la web. Complétalas en Lore → Festividades para recibir: " + h.rewardLabel(),
					ChatFormatting.WHITE);
				continue;
			}
			if (alreadyClaimed) {
				TextUtil.sendBadge(player, "Festividad", ChatFormatting.LIGHT_PURPLE,
					h.emoji() + " " + h.name() + ": ya reclamaste tu aguinaldo de esta temporada (" + h.rewardLabel() + ").",
					ChatFormatting.GRAY);
				continue;
			}

			// Mark claimed atomically first, then grant items & fx natively!
			boolean saved = supa.mutateWorld(draft -> {
				JsonObject hs = draft.has("holidays") && draft.get("holidays").isJsonObject() ? draft.getAsJsonObject("holidays") : new JsonObject();
				JsonObject ys = hs.has(yearKey) && hs.get(yearKey).isJsonObject() ? hs.getAsJsonObject(yearKey) : new JsonObject();
				JsonObject hEntry = ys.has(h.id()) && ys.get(h.id()).isJsonObject() ? ys.getAsJsonObject(h.id()) : new JsonObject();
				JsonObject claimed = hEntry.has("claimed") && hEntry.get("claimed").isJsonObject() ? hEntry.getAsJsonObject("claimed") : new JsonObject();
				if (claimed.has(pid) && claimed.get(pid).getAsBoolean()) return null;
				claimed.addProperty(pid, true);
				hEntry.add("claimed", claimed);
				ys.add(h.id(), hEntry);
				hs.add(yearKey, ys);
				draft.add("holidays", hs);
				return draft;
			}, "Premio festividad " + h.id() + " para " + player.getGameProfile().name() + " (mod)");

			if (!saved) {
				TextUtil.sendBadge(player, "Festividad", ChatFormatting.RED, "No pude registrar tu premio ahora (intenta en un momento).", ChatFormatting.YELLOW);
				continue;
			}

			grantHolidayReward(player, h);
		}
	}

	private static void grantHolidayReward(ServerPlayer player, Holiday h) {
		for (RewardItem ri : h.items()) {
			Identifier id = Identifier.tryParse(ri.id());
			if (id == null) continue;
			Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
			if (item == null) continue;
			ItemStack stack = new ItemStack(item, Math.max(1, ri.count()));
			if (!player.getInventory().add(stack)) {
				ItemEntity drop = new ItemEntity(player.level(), player.getX(), player.getY() + 0.5, player.getZ(), stack);
				player.level().addFreshEntity(drop);
			}
		}
		for (RewardFx rfx : h.fx()) {
			switch (rfx.effectId()) {
				case "regeneration" -> player.addEffect(new MobEffectInstance(MobEffects.REGENERATION, rfx.seconds() * 20, rfx.amplifier(), false, true));
				case "luck" -> player.addEffect(new MobEffectInstance(MobEffects.LUCK, rfx.seconds() * 20, rfx.amplifier(), false, true));
				case "haste" -> player.addEffect(new MobEffectInstance(MobEffects.HASTE, rfx.seconds() * 20, rfx.amplifier(), false, true));
				case "saturation" -> player.addEffect(new MobEffectInstance(MobEffects.SATURATION, rfx.seconds() * 20, rfx.amplifier(), false, true));
				case "speed" -> player.addEffect(new MobEffectInstance(MobEffects.SPEED, rfx.seconds() * 20, rfx.amplifier(), false, true));
				case "night_vision" -> player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, rfx.seconds() * 20, rfx.amplifier(), false, true));
				case "fire_resistance" -> player.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, rfx.seconds() * 20, rfx.amplifier(), false, true));
				default -> {}
			}
		}
		TextUtil.sendTitle(player, h.emoji() + " " + h.name().toUpperCase(), ChatFormatting.GOLD, "¡Premio festivo reclamado!", ChatFormatting.AQUA, 10, 60, 15);
		TextUtil.broadcastBadge(player.level().getServer(), "Festividad", ChatFormatting.LIGHT_PURPLE,
			player.getGameProfile().name() + " recibió su aguinaldo de " + h.emoji() + " " + h.name() + ": " + h.rewardLabel(),
			ChatFormatting.WHITE);
	}
}
