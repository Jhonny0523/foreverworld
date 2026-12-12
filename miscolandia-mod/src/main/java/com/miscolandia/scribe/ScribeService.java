package com.miscolandia.scribe;

import com.miscolandia.config.ModConfig;
import com.miscolandia.util.TextUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.WrittenBookContent;

import java.util.ArrayList;
import java.util.List;

public final class ScribeService {
	private ScribeService() {}

	public static boolean issueCertificate(ServerPlayer player, ModConfig cfg, String rawArg) {
		if (!cfg.isArchivist(player.getGameProfile().name())) {
			TextUtil.sendBadge(player, "Archivo", ChatFormatting.RED, "Solo el Archivista (NotOutContext) puede emitir certificados oficiales.", ChatFormatting.YELLOW);
			return false;
		}

		ItemStack main = player.getMainHandItem();
		if (!main.is(Items.WRITABLE_BOOK)) {
			TextUtil.sendBadge(player, "Certificado", ChatFormatting.YELLOW, "Sostén 1 Libro y Pluma (writable_book) en la mano principal para sellarlo.", ChatFormatting.WHITE);
			return false;
		}

		String[] parts = rawArg.split("\\s*\\|\\s*", 3);
		String titleRaw = parts[0].trim();
		if (titleRaw.isBlank()) titleRaw = "&6&lDocumento Oficial";
		String author = parts.length >= 3 && !parts[2].isBlank() ? parts[2].trim() : player.getGameProfile().name();
		String bodyRaw = parts.length >= 2 && !parts[1].isBlank()
			? parts[1].trim()
			: "&8Archivo Oficial de Miscolandia\n&0Sello verificado por &3" + author + "&0.\n&8TRD Miscolandia";

		String plainTitle = TextUtil.truncate(TextUtil.stripColors(titleRaw), 32);
		List<Filterable<Component>> pages = new ArrayList<>();
		for (String p : bodyRaw.split("\\|\\|")) {
			pages.add(Filterable.passThrough(TextUtil.parseRichText(p.trim().replace("\\n", "\n"))));
		}

		main.shrink(1);
		ItemStack book = new ItemStack(Items.WRITTEN_BOOK, 1);
		book.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(
			Filterable.passThrough(plainTitle),
			author,
			0,
			pages,
			true
		));
		book.set(DataComponents.CUSTOM_NAME, TextUtil.parseRichText(titleRaw));
		book.set(DataComponents.LORE, new ItemLore(List.of(
			Component.literal("Sello Oficial · Archivo Miscolandia").withStyle(ChatFormatting.GOLD),
			Component.literal("Autor: " + author).withStyle(ChatFormatting.GRAY)
		)));

		if (!player.getInventory().add(book)) {
			player.level().addFreshEntity(new ItemEntity(player.level(), player.getX(), player.getY() + 0.5, player.getZ(), book));
		}
		TextUtil.sendBadge(player, "Certificado", ChatFormatting.GOLD, "Sellado: \"" + plainTitle + "\" (" + pages.size() + " pág., autor: " + author + ").", ChatFormatting.WHITE);
		return true;
	}

	public static boolean issueStampedPaper(ServerPlayer player, ModConfig cfg, String rawArg) {
		if (!cfg.isArchivist(player.getGameProfile().name())) {
			TextUtil.sendBadge(player, "Archivo", ChatFormatting.RED, "Solo el Archivista (NotOutContext) puede expedir papel oficial.", ChatFormatting.YELLOW);
			return false;
		}
		ItemStack main = player.getMainHandItem();
		if (!main.is(Items.PAPER)) {
			TextUtil.sendBadge(player, "Papel", ChatFormatting.YELLOW, "Sostén 1 hoja de Papel en la mano principal.", ChatFormatting.WHITE);
			return false;
		}

		String[] parts = rawArg.split("\\s*\\|\\s*", 2);
		String nameRaw = parts[0].trim();
		String loreRaw = parts.length > 1 ? parts[1].trim() : "&7Documento foliado del Archivo Nacional";
		main.shrink(1);

		ItemStack paper = new ItemStack(Items.PAPER, 1);
		paper.set(DataComponents.CUSTOM_NAME, TextUtil.parseRichText(nameRaw));
		paper.set(DataComponents.LORE, new ItemLore(List.of(TextUtil.parseRichText(loreRaw))));
		if (!player.getInventory().add(paper)) {
			player.level().addFreshEntity(new ItemEntity(player.level(), player.getX(), player.getY() + 0.5, player.getZ(), paper));
		}
		TextUtil.sendBadge(player, "Papel", ChatFormatting.AQUA, "Foliado oficial entregado: " + TextUtil.stripColors(nameRaw), ChatFormatting.WHITE);
		return true;
	}
}
