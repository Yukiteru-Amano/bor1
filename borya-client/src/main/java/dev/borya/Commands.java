package dev.borya;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Клиентские команды: работают только у тебя, на сервер не отправляются. */
final class Commands {
    private Commands() {}

    private static int reply(CommandContext<FabricClientCommandSource> c, String s) {
        c.getSource().sendFeedback(Text.literal("[" + BoryaClient.CONFIG.name + "] " + s).formatted(Formatting.GRAY));
        return 1;
    }

    static void register(CommandDispatcher<FabricClientCommandSource> d) {
        d.register(ClientCommandManager.literal("borya")
                .executes(c -> reply(c, "/borya mute | unmute | hide | show | meow | eye <выражение> | come | talk <1-5> | name <имя> | nick <как звать тебя> | stats | topics | say <тема> | reload"))
                .then(ClientCommandManager.literal("mute").executes(c -> {
                    BoryaClient.CONFIG.muted = true;
                    BoryaClient.CONFIG.save();
                    return reply(c, "Окей, молчу. Просто хожу рядом.");
                }))
                .then(ClientCommandManager.literal("unmute").executes(c -> {
                    BoryaClient.CONFIG.muted = false;
                    BoryaClient.CONFIG.save();
                    return reply(c, "Ура, можно болтать!");
                }))
                .then(ClientCommandManager.literal("hide").executes(c -> {
                    BoryaClient.CONFIG.visible = false;
                    BoryaClient.CONFIG.save();
                    return reply(c, "Спрятался. Говорить всё равно буду, если не мьютнешь.");
                }))
                .then(ClientCommandManager.literal("show").executes(c -> {
                    BoryaClient.CONFIG.visible = true;
                    BoryaClient.CONFIG.save();
                    return reply(c, "Я тут!");
                }))
                .then(ClientCommandManager.literal("meow").executes(c -> {
                    BoryaClient.CONFIG.meow = !BoryaClient.CONFIG.meow;
                    BoryaClient.CONFIG.save();
                    return reply(c, BoryaClient.CONFIG.meow ? "Мяу включено." : "Мяу выключено.");
                }))
                .then(ClientCommandManager.literal("eye")
                        .then(ClientCommandManager.argument("name", StringArgumentType.greedyString()).executes(c -> {
                            String nm = StringArgumentType.getString(c, "name");
                            BoryaClient.COMPANION.eyes().express(nm, 120);
                            return reply(c, "Выражение: " + nm);
                        })))
                .then(ClientCommandManager.literal("come").executes(c -> {
                    BoryaClient.COMPANION.come(MinecraftClient.getInstance());
                    BoryaClient.SPEAKER.force(MinecraftClient.getInstance(), "follow_me", null);
                    return 1;
                }))
                .then(ClientCommandManager.literal("talk")
                        .then(ClientCommandManager.argument("level", IntegerArgumentType.integer(1, 5)).executes(c -> {
                            BoryaClient.CONFIG.talkative = IntegerArgumentType.getInteger(c, "level");
                            BoryaClient.CONFIG.save();
                            return reply(c, "Болтливость: " + BoryaClient.CONFIG.talkative + " из 5");
                        })))
                .then(ClientCommandManager.literal("name")
                        .then(ClientCommandManager.argument("text", StringArgumentType.greedyString()).executes(c -> {
                            BoryaClient.CONFIG.name = StringArgumentType.getString(c, "text").trim();
                            BoryaClient.CONFIG.clamp();
                            BoryaClient.CONFIG.save();
                            return reply(c, "Теперь меня зовут " + BoryaClient.CONFIG.name);
                        })))
                .then(ClientCommandManager.literal("nick")
                        .then(ClientCommandManager.argument("text", StringArgumentType.greedyString()).executes(c -> {
                            BoryaClient.CONFIG.nick = StringArgumentType.getString(c, "text").trim();
                            BoryaClient.CONFIG.save();
                            return reply(c, "Буду звать тебя " + BoryaClient.CONFIG.nick);
                        })))
                .then(ClientCommandManager.literal("reload").executes(c -> {
                    BoryaClient.LINES.load();
                    return reply(c, "Реплик загружено: " + BoryaClient.LINES.lineCount() + " в " + BoryaClient.LINES.topicCount() + " темах");
                }))
                .then(ClientCommandManager.literal("stats").executes(c -> {
                    Memory m = BoryaClient.MEMORY;
                    return reply(c, "Вместе: " + (m.totalSeconds / 3600) + " ч " + ((m.totalSeconds / 60) % 60) + " мин, серверов: "
                            + m.servers.size() + ", знакомых ников: " + m.players.size() + ", смертей: " + m.deaths
                            + ", реплик: " + BoryaClient.LINES.lineCount());
                }))
                .then(ClientCommandManager.literal("topics").executes(c -> {
                    List<String> t = new ArrayList<>(BoryaClient.LINES.topics());
                    Collections.sort(t);
                    return reply(c, t.size() + " тем: " + String.join(", ", t));
                }))
                .then(ClientCommandManager.literal("say")
                        .then(ClientCommandManager.argument("topic", StringArgumentType.word()).executes(c -> {
                            String topic = StringArgumentType.getString(c, "topic");
                            if (!BoryaClient.LINES.has(topic)) return reply(c, "Нет такой темы: " + topic);
                            BoryaClient.SPEAKER.force(MinecraftClient.getInstance(), topic, U.m("name", "Notch", "item", "Алмаз", "count", "7",
                                    "days", "5", "prev_server", "survival.example.net", "from_name", "выживание", "to_name", "бедварс",
                                    "block", "Булыжник", "level", "30", "hp", "3", "deaths", "12", "hours", "3"));
                            return 1;
                        }))));
    }
}
