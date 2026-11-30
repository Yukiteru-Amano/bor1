package dev.borya;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Боря (клиентский): напарник, который ходит за тобой на любом сервере.
 * Всё происходит только на твоей стороне: сервер ничего не видит и не получает.
 */
public class BoryaClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("borya");

    public static Config CONFIG;
    public static Memory MEMORY;
    public static Lines LINES;
    public static Mood MOOD;
    public static Speaker SPEAKER;
    public static Companion COMPANION;
    public static Brain BRAIN;

    private int errors;

    @Override
    public void onInitializeClient() {
        CONFIG = Config.load();
        MEMORY = Memory.load();
        LINES = new Lines();
        LINES.load();
        MOOD = new Mood();
        SPEAKER = new Speaker();
        COMPANION = new Companion();
        BRAIN = new Brain();
        SPEAKER.onSpoke = COMPANION::speak;
        SPEAKER.baseCtx = BRAIN::baseCtx;

        LOG.info("Боря на связи: {} реплик в {} темах", LINES.lineCount(), LINES.topicCount());

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (errors > 50) return; // если что-то сломалось — не роняем игру, а тихо отключаемся
            try {
                COMPANION.tick(mc);
                BRAIN.tick(mc);
                SPEAKER.tick(mc);
            } catch (Throwable t) {
                if (++errors <= 3) LOG.error("Ошибка в тике Бори", t);
            }
        });

        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> guard(() -> BRAIN.onJoin(mc)));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> guard(() -> BRAIN.onLeave()));
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> guard(() -> BRAIN.onLeave()));

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) guard(() -> BRAIN.onChat(message.getString(), null));
        });
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, time) ->
                guard(() -> BRAIN.onChat(message.getString(), sender == null ? null : sender.getName())));

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> Commands.register(dispatcher));
    }

    private void guard(Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            if (++errors <= 3) LOG.error("Ошибка Бори", t);
        }
    }
}
