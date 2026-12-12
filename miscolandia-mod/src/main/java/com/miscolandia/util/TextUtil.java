package com.miscolandia.util;

import com.mojang.math.Transformation;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class TextUtil {
	private static final Map<Character, ChatFormatting> LEGACY_CODES = Map.ofEntries(
		Map.entry('0', ChatFormatting.BLACK),
		Map.entry('1', ChatFormatting.DARK_BLUE),
		Map.entry('2', ChatFormatting.DARK_GREEN),
		Map.entry('3', ChatFormatting.DARK_AQUA),
		Map.entry('4', ChatFormatting.DARK_RED),
		Map.entry('5', ChatFormatting.DARK_PURPLE),
		Map.entry('6', ChatFormatting.GOLD),
		Map.entry('7', ChatFormatting.GRAY),
		Map.entry('8', ChatFormatting.DARK_GRAY),
		Map.entry('9', ChatFormatting.BLUE),
		Map.entry('a', ChatFormatting.GREEN),
		Map.entry('b', ChatFormatting.AQUA),
		Map.entry('c', ChatFormatting.RED),
		Map.entry('d', ChatFormatting.LIGHT_PURPLE),
		Map.entry('e', ChatFormatting.YELLOW),
		Map.entry('f', ChatFormatting.WHITE)
	);

	private TextUtil() {}

	public static String normalize(String s) {
		if (s == null) return "";
		String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
		return n.toLowerCase(Locale.ROOT).trim();
	}

	public static MutableComponent badge(String label, ChatFormatting color) {
		return Component.literal("[" + label + "] ").withStyle(Style.EMPTY.withColor(color).withBold(true));
	}

	public static void sendBadge(ServerPlayer player, String label, ChatFormatting color, String message, ChatFormatting msgColor) {
		if (player == null) return;
		player.sendSystemMessage(Component.empty()
			.append(badge(label, color))
			.append(Component.literal(message).withStyle(msgColor)));
	}

	public static MutableComponent clickableButton(String label, ChatFormatting color, String command, String hover) {
		return Component.literal("[" + label + "]")
			.withStyle(Style.EMPTY
				.withColor(color)
				.withBold(true)
				.withClickEvent(new ClickEvent.RunCommand(command))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal(hover).withStyle(ChatFormatting.GRAY))));
	}

	public static void broadcastBadge(MinecraftServer server, String label, ChatFormatting color, String message, ChatFormatting msgColor) {
		if (server == null) return;
		MutableComponent comp = Component.empty()
			.append(badge(label, color))
			.append(Component.literal(message).withStyle(msgColor));
		server.getPlayerList().broadcastSystemMessage(comp, false);
	}

	public static void sendTitle(ServerPlayer p, String title, ChatFormatting titleColor, String subtitle, ChatFormatting subColor, int fadeIn, int stay, int fadeOut) {
		if (p == null) return;
		p.connection.send(new ClientboundSetTitlesAnimationPacket(fadeIn, stay, fadeOut));
		p.connection.send(new ClientboundSetSubtitleTextPacket(Component.literal(subtitle == null ? "" : subtitle).withStyle(subColor == null ? ChatFormatting.GRAY : subColor)));
		p.connection.send(new ClientboundSetTitleTextPacket(Component.literal(title == null ? "" : title).withStyle(Style.EMPTY.withColor(titleColor == null ? ChatFormatting.GOLD : titleColor).withBold(true))));
	}

	public static void broadcastTitle(MinecraftServer server, String title, ChatFormatting titleColor, String subtitle, ChatFormatting subColor, int fadeIn, int stay, int fadeOut) {
		if (server == null) return;
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			sendTitle(p, title, titleColor, subtitle, subColor, fadeIn, stay, fadeOut);
		}
	}

	public static void sendActionBar(ServerPlayer p, String text, ChatFormatting color) {
		if (p == null) return;
		p.connection.send(new ClientboundSetActionBarTextPacket(Component.literal(text).withStyle(color == null ? ChatFormatting.GOLD : color)));
	}

	public static void broadcastActionBar(MinecraftServer server, String text, ChatFormatting color) {
		if (server == null) return;
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			sendActionBar(p, text, color);
		}
	}

	public static void playSoundPlayer(ServerPlayer p, Holder<SoundEvent> sound, float volume, float pitch) {
		if (p == null || sound == null) return;
		p.connection.send(new ClientboundSoundPacket(
			sound, SoundSource.RECORDS,
			p.getX(), p.getY(), p.getZ(),
			volume, pitch, ThreadLocalRandom.current().nextLong()));
	}

	public static void playSoundAll(MinecraftServer server, Holder<SoundEvent> sound, float volume, float pitch) {
		if (server == null || sound == null) return;
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			playSoundPlayer(p, sound, volume, pitch);
		}
	}

	public static void playSoundAll(MinecraftServer server, SoundEvent sound, float volume, float pitch) {
		if (sound == null) return;
		playSoundAll(server, BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound), volume, pitch);
	}

	public static void playSoundAll(MinecraftServer server, String soundId, float volume, float pitch) {
		if (server == null || soundId == null || soundId.isBlank()) return;
		Identifier id = Identifier.tryParse(soundId.trim());
		if (id == null) return;
		SoundEvent se = BuiltInRegistries.SOUND_EVENT.getOptional(id).orElse(null);
		if (se == null) return;
		playSoundAll(server, BuiltInRegistries.SOUND_EVENT.wrapAsHolder(se), volume, pitch);
	}

	public static void playCustomSoundPlayer(ServerPlayer p, String namespace, String path, float volume, float pitch) {
		if (p == null || namespace == null || path == null) return;
		Holder<SoundEvent> holder = Holder.direct(SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(namespace, path)));
		p.connection.send(new ClientboundSoundPacket(
			holder, SoundSource.RECORDS,
			p.getX(), p.getY(), p.getZ(),
			volume, pitch, ThreadLocalRandom.current().nextLong()));
	}

	public static void playCustomSoundAll(MinecraftServer server, String namespace, String path, float volume, float pitch) {
		if (server == null) return;
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			playCustomSoundPlayer(p, namespace, path, volume, pitch);
		}
	}

	public static void stopMusicPlayer(ServerPlayer p) {
		if (p == null) return;
		p.connection.send(new ClientboundStopSoundPacket(null, SoundSource.RECORDS));
	}

	public static void stopMusicAll(MinecraftServer server) {
		if (server == null) return;
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			stopMusicPlayer(p);
		}
	}

	public static void spawnCelebrationFireworks(MinecraftServer server, int count, int[] rgbColors) {
		if (server == null) return;
		int[][] offsets = {{4, 4}, {-4, 4}, {4, -4}, {-4, -4}, {0, 6}, {6, 0}};
		IntList cols = IntList.of(rgbColors != null && rgbColors.length > 0 ? rgbColors : new int[]{0xFFD700, 0x55FFFF, 0xFF55FF});
		FireworkExplosion.Shape[] shapes = {FireworkExplosion.Shape.STAR, FireworkExplosion.Shape.LARGE_BALL, FireworkExplosion.Shape.BURST};
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			ServerLevel lvl = p.level();
			for (int i = 0; i < Math.max(1, Math.min(6, count)); i++) {
				int[] off = offsets[i % offsets.length];
				ItemStack stack = new ItemStack(Items.FIREWORK_ROCKET);
				stack.set(DataComponents.FIREWORKS, new Fireworks(1 + (i % 2), List.of(
					new FireworkExplosion(shapes[i % shapes.length], cols, IntList.of(0xFFFFFF, 0xFFD700), true, true)
				)));
				FireworkRocketEntity rocket = new FireworkRocketEntity(lvl, p.getX() + off[0], p.getY() + 1.5, p.getZ() + off[1], stack);
				lvl.addFreshEntity(rocket);
			}
		}
	}

	public static UUID spawnBlockDisplay(
		ServerLevel lvl,
		double x, double y, double z,
		BlockState state,
		float sx, float sy, float sz,
		float yawRad, float pitchRad, float rollRad,
		String tag
	) {
		EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.withDefaultNamespace("block_display")).orElse(null);
		if (type == null || !(type.create(lvl, EntitySpawnReason.EVENT) instanceof Display.BlockDisplay bd)) return null;
		bd.setPos(x, y, z);
		bd.setBlockState(state);
		bd.setBrightnessOverride(Brightness.FULL_BRIGHT);
		bd.setViewRange(8.0f);
		bd.setPosRotInterpolationDuration(3);
		bd.setTransformationInterpolationDuration(3);
		applyCenteredTransform(bd, sx, sy, sz, yawRad, pitchRad, rollRad);
		if (tag != null && !tag.isBlank()) bd.addTag(tag);
		lvl.addFreshEntity(bd);
		return bd.getUUID();
	}

	public static void updateDisplayTransform(Display d, float sx, float sy, float sz, float yawRad, float pitchRad, float rollRad) {
		if (d == null) return;
		d.setTransformationInterpolationDelay(0);
		d.setTransformationInterpolationDuration(3);
		applyCenteredTransform(d, sx, sy, sz, yawRad, pitchRad, rollRad);
	}

	private static void applyCenteredTransform(Display d, float sx, float sy, float sz, float yawRad, float pitchRad, float rollRad) {
		Quaternionf rot = new Quaternionf().rotationYXZ(yawRad, pitchRad, rollRad);
		Vector3f tr = new Vector3f(-0.5f * sx, -0.5f * sy, -0.5f * sz);
		rot.transform(tr);
		d.setTransformation(new Transformation(tr, rot, new Vector3f(sx, sy, sz), new Quaternionf()));
	}

	public static UUID spawnTextBanner(ServerLevel lvl, double x, double y, double z, Component text, String tag) {
		EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.withDefaultNamespace("text_display")).orElse(null);
		if (type == null || !(type.create(lvl, EntitySpawnReason.EVENT) instanceof Display.TextDisplay disp)) return null;
		disp.setPos(x, y, z);
		disp.setText(text);
		disp.setBillboardConstraints(Display.BillboardConstraints.CENTER);
		disp.setBrightnessOverride(Brightness.FULL_BRIGHT);
		disp.setViewRange(8.0f);
		disp.setPosRotInterpolationDuration(3);
		if (tag != null && !tag.isBlank()) disp.addTag(tag);
		lvl.addFreshEntity(disp);
		return disp.getUUID();
	}

	public static void discardEntity(ServerLevel lvl, UUID id) {
		if (lvl == null || id == null) return;
		Entity e = lvl.getEntity(id);
		if (e != null) e.discard();
	}

	public static BlockState block(String vanillaId) {
		return BuiltInRegistries.BLOCK
			.getOptional(Identifier.withDefaultNamespace(vanillaId))
			.orElse(Blocks.STONE)
			.defaultBlockState();
	}

	public static ChatFormatting parseColor(String name, ChatFormatting fallback) {
		if (name == null || name.isBlank()) return fallback;
		String norm = name.trim().toLowerCase(Locale.ROOT);
		for (ChatFormatting cf : LEGACY_CODES.values()) {
			if (cf.name().equalsIgnoreCase(norm)) return cf;
		}
		return fallback;
	}

	/**
	 * Parsea códigos estilo Minecraft (&6, &l, &#RRGGBB, §a) a Component rico vanilla.
	 */
	public static MutableComponent parseRichText(String raw) {
		String s = raw == null ? "" : raw.replace('§', '&');
		MutableComponent root = Component.empty();
		Style style = Style.EMPTY;
		StringBuilder buf = new StringBuilder();

		for (int i = 0; i < s.length(); i++) {
			char ch = s.charAt(i);
			if (ch == '&' && i + 1 < s.length()) {
				char nx = s.charAt(i + 1);
				if (nx == '#' && i + 7 < s.length()) {
					String hex = s.substring(i + 2, i + 8);
					if (hex.matches("[0-9A-Fa-f]{6}")) {
						if (!buf.isEmpty()) {
							root.append(Component.literal(buf.toString()).withStyle(style));
							buf.setLength(0);
						}
						style = Style.EMPTY.withColor(TextColor.fromRgb(Integer.parseInt(hex, 16)));
						i += 7;
						continue;
					}
				}
				char low = Character.toLowerCase(nx);
				if (LEGACY_CODES.containsKey(low) || low == 'l' || low == 'o' || low == 'n' || low == 'm' || low == 'k' || low == 'r') {
					if (!buf.isEmpty()) {
						root.append(Component.literal(buf.toString()).withStyle(style));
						buf.setLength(0);
					}
					if (LEGACY_CODES.containsKey(low)) {
						style = Style.EMPTY.withColor(LEGACY_CODES.get(low));
					} else if (low == 'l') style = style.withBold(true);
					else if (low == 'o') style = style.withItalic(true);
					else if (low == 'n') style = style.withUnderlined(true);
					else if (low == 'm') style = style.withStrikethrough(true);
					else if (low == 'k') style = style.withObfuscated(true);
					else style = Style.EMPTY;
					i += 1;
					continue;
				}
			}
			buf.append(ch);
		}
		if (!buf.isEmpty()) {
			root.append(Component.literal(buf.toString()).withStyle(style));
		}
		return root;
	}

	public static String stripColors(String raw) {
		if (raw == null) return "";
		return raw.replaceAll("[&§]#[0-9A-Fa-f]{6}", "").replaceAll("[&§][0-9a-fA-Fk-oK-OrR]", "");
	}

	public static String truncate(String s, int max) {
		if (s == null) return "";
		String t = s.replaceAll("\\s+", " ").trim();
		return t.length() <= max ? t : t.substring(0, Math.max(0, max - 1)) + "…";
	}
}
