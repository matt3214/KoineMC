package io.github.matt3214.koinemc.lens;

import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/** Searchable list of the KoineMC words (Greek or English), with the word card on the right. */
public final class LexiconScreen extends Screen {
    private static final int ROW = 20;
    private final @Nullable Screen parent;
    private EditBox search;
    private List<LexiconData.Entry> results = List.of();
    private LexiconData.Entry selected;
    private int scroll;
    private int listX, listY, listW, listH;

    public LexiconScreen(@Nullable Screen parent) {
        super(Component.translatable("koinelens.lexicon.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        listX = 10;
        listY = 46;
        listW = Math.max(140, width - WordCard.WIDTH - 30);
        listH = height - listY - 10;
        String old = search == null ? "" : search.getValue();
        search = new EditBox(font, listX, 22, listW, 18, Component.translatable("koinelens.lexicon.search"));
        search.setHint(Component.translatable("koinelens.lexicon.search"));
        search.setValue(old);
        search.setResponder(q -> refresh());
        addRenderableWidget(search);
        setInitialFocus(search);
        refresh();
    }

    private void refresh() {
        results = Lexicon.get().search(search.getValue());
        scroll = 0;
        if (selected == null || !results.contains(selected)) selected = results.isEmpty() ? null : results.get(0);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        g.drawCenteredString(font, title, width / 2, 8, 0xFFFFE070);
        g.fill(listX, listY, listX + listW, listY + listH, 0x80000000);
        g.enableScissor(listX, listY, listX + listW, listY + listH);
        int visible = listH / ROW + 1;
        for (int i = scroll; i < results.size() && i < scroll + visible; i++) {
            LexiconData.Entry e = results.get(i);
            int y = listY + (i - scroll) * ROW;
            boolean hover = mouseX >= listX && mouseX < listX + listW && mouseY >= y && mouseY < y + ROW && mouseY < listY + listH;
            if (e == selected) g.fill(listX, y, listX + listW, y + ROW, 0x60D8B060);
            else if (hover) g.fill(listX, y, listX + listW, y + ROW, 0x30FFFFFF);
            ItemStack pic = Lexicon.picture(e);
            if (!pic.isEmpty()) g.renderFakeItem(pic, listX + 2, y + 2);
            g.drawString(font, e.greek(), listX + 22, y + 6, 0xFFFFFFFF);
            int gx = listX + 26 + font.width(e.greek());
            g.drawString(font, e.english(), gx, y + 6, 0xFF9A9A9A);
        }
        g.disableScissor();
        String count = results.size() + " / " + Lexicon.get().entries().size();
        g.drawString(font, count, listX + listW - font.width(count), 8, 0xFF808080);
        if (selected != null) {
            WordCard.render(g, new WordCard.Content(null, selected, false, null), width - WordCard.WIDTH - 10, listY);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent ev, boolean doubleClick) {
        if (ev.x() >= listX && ev.x() < listX + listW && ev.y() >= listY && ev.y() < listY + listH) {
            int i = scroll + (int) ((ev.y() - listY) / ROW);
            if (i >= 0 && i < results.size()) {
                selected = results.get(i);
                return true;
            }
        }
        return super.mouseClicked(ev, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double h, double v) {
        int max = Math.max(0, results.size() - listH / ROW);
        scroll = Math.max(0, Math.min(max, scroll - (int) Math.signum(v) * 3));
        return true;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
