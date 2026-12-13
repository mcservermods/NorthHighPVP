package dev.pvpkits;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.TypedKey;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import io.papermc.paper.registry.event.RegistryEvents;
import io.papermc.paper.registry.keys.DialogKeys;
import io.papermc.paper.registry.keys.tags.DialogTagKeys;
import io.papermc.paper.tag.PostFlattenTagRegistrar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.jspecify.annotations.NullMarked;

import java.util.List;

/**
 * Registers a small static dialog and puts it on the ESC (pause) menu and the
 * G quick-actions menu. Clicking its button makes the plugin show the real,
 * per-player kit menu (see PvpKits#openMenu).
 */
@NullMarked
public class PvpKitsBootstrap implements PluginBootstrap {

    public static final Key OPEN_KEY = Key.key("pvpkits", "open");
    public static final Key GUIDE_KEY = Key.key("pvpkits", "guide");
    public static final Key STATS_KEY = Key.key("pvpkits", "stats");
    public static final Key FULLBRIGHT_KEY = Key.key("pvpkits", "fullbright");
    public static final TypedKey<Dialog> MENU = DialogKeys.create(Key.key("pvpkits", "menu"));

    @Override
    public void bootstrap(BootstrapContext context) {
        context.getLifecycleManager().registerEventHandler(
                RegistryEvents.DIALOG.compose(),
                event -> event.registry().register(
                        MENU,
                        builder -> builder
                                .base(DialogBase.builder(Component.text("PvP Kits", NamedTextColor.GOLD))
                                        .externalTitle(Component.text("PvP Kits", NamedTextColor.GOLD))
                                        .body(List.of(DialogBody.plainMessage(
                                                Component.text("Get kills to unlock better kits. "
                                                        + "Open the menu to see your progress and equip a kit."))))
                                        .canCloseWithEscape(true)
                                        .build())
                                .type(DialogType.multiAction(
                                        List.of(
                                                ActionButton.create(
                                                        Component.text("Open kit menu", NamedTextColor.GREEN),
                                                        Component.text("See your kills and equip unlocked kits"),
                                                        200,
                                                        DialogAction.customClick(OPEN_KEY, null)),
                                                ActionButton.create(
                                                        Component.text("How the server works", NamedTextColor.YELLOW),
                                                        Component.text("Read the server guide"),
                                                        200,
                                                        DialogAction.customClick(GUIDE_KEY, null)),
                                                ActionButton.create(
                                                        Component.text("My stats", NamedTextColor.AQUA),
                                                        Component.text("Kills, deaths, streaks and kit progress"),
                                                        200,
                                                        DialogAction.customClick(STATS_KEY, null)),
                                                ActionButton.create(
                                                        Component.text("Toggle fullbright", NamedTextColor.YELLOW),
                                                        Component.text("Turn permanent night vision on or off"),
                                                        200,
                                                        DialogAction.customClick(FULLBRIGHT_KEY, null))),
                                        ActionButton.create(Component.text("Back"), null, 200, null),
                                        1))
                )
        );

        context.getLifecycleManager().registerEventHandler(
                LifecycleEvents.TAGS.postFlatten(RegistryKey.DIALOG),
                event -> {
                    PostFlattenTagRegistrar<Dialog> registrar = event.registrar();
                    registrar.addToTag(DialogTagKeys.PAUSE_SCREEN_ADDITIONS, List.of(MENU));
                    registrar.addToTag(DialogTagKeys.QUICK_ACTIONS, List.of(MENU));
                }
        );
    }
}
