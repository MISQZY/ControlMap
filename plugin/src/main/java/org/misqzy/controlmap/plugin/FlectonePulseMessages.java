package org.misqzy.controlmap.plugin;

import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.flectone.pulse.FlectonePulseAPI;
import net.flectone.pulse.constant.MessageFlag;
import net.flectone.pulse.constant.ModuleName;
import net.flectone.pulse.dispatcher.MessageDispatcher;
import net.flectone.pulse.model.event.EventMetadata;
import net.flectone.pulse.model.event.message.context.MessageContext;
import net.flectone.pulse.model.value.Destination;
import net.flectone.pulse.model.value.Range;
import net.flectone.pulse.service.FPlayerService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

final class FlectonePulseMessages {
    private static volatile boolean reportedFailure;

    private FlectonePulseMessages() {}

    static boolean trySend(Player player, String message, Logger logger) {
        if (!Bukkit.getPluginManager().isPluginEnabled("FlectonePulse")) {
            return false;
        }
        try {
            boolean accepted = Pulse.send(player, message);
            if (accepted) {
                reportedFailure = false;
            }
            return accepted;
        } catch (RuntimeException | LinkageError exception) {
            if (!reportedFailure) {
                logger.log(Level.WARNING, "Could not dispatch a message through FlectonePulse", exception);
                reportedFailure = true;
            }
            return false;
        }
    }

    private static final class Pulse {
        private static final MessageFlag[] PLAYER_INPUT_FLAGS = {
                MessageFlag.LEGACY_COLOR_CONVERSION, MessageFlag.REMOVE_DISABLED_TAGS, MessageFlag.URL_PROCESSING,
                MessageFlag.ITEM_DETECTION, MessageFlag.MENTION_MODULE, MessageFlag.QUESTIONANSWER_MODULE,
                MessageFlag.REPLACEMENT_MODULE, MessageFlag.TRANSLATE_MODULE, MessageFlag.NICKNAME_MODULE,
                MessageFlag.INVISIBLE_NAME_DETECTION, MessageFlag.VIOLATION_PROCESSING, MessageFlag.SWEAR_MODULE,
                MessageFlag.CAPS_MODULE, MessageFlag.FLOOD_MODULE, MessageFlag.FIXATION_MODULE,
                MessageFlag.DELETE_MODULE, MessageFlag.PADDING_MODULE, MessageFlag.USE_CACHE
        };

        private static boolean send(Player player, String message) {
            var pulse = FlectonePulseAPI.getInstance();
            if (pulse == null || !pulse.isReady() || FlectonePulseAPI.isDisabling()) {
                return false;
            }
            var recipient = pulse.get(FPlayerService.class).getFPlayer(player.getUniqueId());
            if (recipient == null || recipient.isUnknown() || !recipient.isOnline()) {
                return false;
            }
            var metadata = EventMetadata.builder()
                    .destination(Destination.EMPTY_CHAT)
                    .range(Range.Type.PLAYER)
                    .messageContext(receiver -> {
                        var context = MessageContext.builder().module(ModuleName.ADDON)
                                .sender(recipient).receiver(receiver).message(message).flag(MessageFlag.PLAYER_MESSAGE, false);
                        for (MessageFlag flag : PLAYER_INPUT_FLAGS) {
                            context.flag(flag, false);
                        }
                        return context.build();
                    })
                    .build();
            pulse.get(MessageDispatcher.class).dispatch(metadata, Set.of(recipient));
            return true;
        }
    }
}
