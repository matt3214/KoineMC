package io.github.matt3214.koinemc.numerals.compat;

import io.github.matt3214.koinemc.numerals.NumeralsConfig;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/** A plain options screen, opened from Mod Menu. */
public class ConfigScreen extends Screen {
    private final Screen parent;
    private int row;

    public ConfigScreen(Screen parent) {
        super(Component.translatable("koinenumerals.config.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        NumeralsConfig c = NumeralsConfig.get();
        row = 0;
        toggle("enabled", c.enabled, v -> c.enabled = v);
        toggle("itemCounts", c.itemCounts, v -> c.itemCounts = v);
        toggle("xpLevel", c.xpLevel, v -> c.xpLevel = v);
        toggle("debugScreen", c.debugScreen, v -> c.debugScreen = v);
        toggle("translatedText", c.translatedText, v -> c.translatedText = v);
        toggle("keraia", c.keraia, v -> c.keraia = v);
        toggle("uppercase", c.uppercase, v -> c.uppercase = v);
        toggle("keyFix", c.keyFix, v -> c.keyFix = v);
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                .bounds(width / 2 - 100, 40 + 24 * row + 8, 200, 20).build());
    }

    private void toggle(String key, boolean value, Consumer<Boolean> set) {
        addRenderableWidget(CycleButton.onOffBuilder(value).create(
                width / 2 - 100, 40 + 24 * row++, 200, 20,
                Component.translatable("koinenumerals.config." + key),
                (button, v) -> { set.accept(v); NumeralsConfig.save(); }));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        g.drawCenteredString(font, title, width / 2, 15, 0xFFFFFFFF);
        g.drawCenteredString(font, Component.literal(NumeralsConfig.number(1574)), width / 2, 27, 0xFFA0A0A0);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
