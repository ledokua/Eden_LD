package net.ledok.eden_ld.client.hub;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.client.HubGlyphs;
import net.ledok.eden_ld.client.profile.ProfileBackgrounds;
import net.ledok.eden_ld.client.theme.HubTheme;
import net.ledok.eden_ld.client.theme.HubThemes;
import net.ledok.eden_ld.client.theme.ThemePreview;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubPayloads.WardrobeItem;
import net.ledok.vectorlib.client.canvas.CanvasGroup;
import net.ledok.vectorlib.client.canvas.CanvasNode;
import net.ledok.vectorlib.client.canvas.Shapes;
import net.ledok.vectorlib.client.canvas.Stroke;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Grid;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Justify;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.canvas.widget.Modal;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;
import net.ledok.vectorlib.client.canvas.widget.TextField;
import net.ledok.vectorlib.client.canvas.widget.UiSounds;
import net.ledok.vectorlib.client.canvas.widget.Widget;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The Wardrobe tab: every look a player can own, by category (profile backgrounds, hub themes —
 * room for character cosmetics later), filtered by ownership and availability. Select a look to
 * preview it and see its available actions.
 */
final class WardrobeTab {

    private static final float LANE = 6;
    private static final float GAP = 5;
    private static final float CARD_MIN = 130;
    private static final float PICTURE_H = 62;

    enum Category { BACKGROUNDS, THEMES, TITLES }

    enum Filter { ALL, OWNED, SHOP }

    /** Kept while the game runs (like the other tabs' choices). */
    private static Category category = Category.BACKGROUNDS;
    private static Filter filter = Filter.ALL;
    private static final Map<Category, String> SELECTED_LOOKS = new EnumMap<>(Category.class);

    private WardrobeTab() {
    }

    /** {@link #registerTourLocator} ran (the first build: the Wardrobe's tour starts from this tab's help). */
    private static boolean tourLocator;

    /**
     * The Wardrobe tour points at the filters, the grid and the first card, which the Titles category doesn't have,
     * and the category stays as the player left it: a tour started on Titles highlighted nothing (features review
     * finding 15). Asked for one of those parts while the open Wardrobe shows Titles (only a spotlight asks), this
     * goes back to Backgrounds / All, rebuilt on the next frame (not inside the spotlight's draw); the part is found
     * there from then on.
     */
    private static void registerTourLocator() {
        if (tourLocator) {
            return;
        }
        tourLocator = true;
        net.ledok.vectorlib.client.presentation.Spotlight.registerLocator((screen, id) -> {
            if (category == Category.TITLES && screen instanceof HubScreen hub && HubState.lastTab == HubTab.WARDROBE
                    && (id.equals(HubSpotlights.WARDROBE_FILTERS) || id.equals(HubSpotlights.WARDROBE_GRID)
                    || id.equals(HubSpotlights.WARDROBE_FIRST))) {
                category = Category.BACKGROUNDS;
                filter = Filter.ALL;
                net.minecraft.client.Minecraft.getInstance().tell(() -> {
                    if (net.minecraft.client.Minecraft.getInstance().screen == hub) {
                        hub.onWardrobeData();
                    }
                });
            }
            return null;
        });
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.hub.wardrobe." + key, args);
    }

    static void build(HubScreen screen, Flex content) {
        registerTourLocator();
        HubPayloads.WardrobeData data = HubState.wardrobeData;
        float width = HubScreen.innerWidth();
        boolean compact = HubWindow.compact();
        if (data == null) {
            Flex center = Flex.column().justify(Justify.CENTER).alignItems(Align.CENTER);
            center.sizing(Sizing.fill(), Sizing.expand());
            center.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.home.loading"), EdenParchment.INK_DIM));
            content.item(center);
            return;
        }
        Flex header = Flex.row().gap(3).alignItems(Align.CENTER);
        header.sizing(Sizing.fill(), Sizing.content());
        var categories = EdenParchment.tabs(List.of(Category.values()),
                candidate -> tr("category." + candidate.name().toLowerCase(Locale.ROOT)), category, candidate -> {
                    category = candidate;
                    screen.onWardrobeData();
                }, 50, "wardrobe/category");
        categories.id(HubSpotlights.WARDROBE_CATEGORIES);
        header.item(categories);
        header.spacer();
        if (category == Category.TITLES) {
            // Titles have no shop yet: the slot count stands where the filters are.
            HubPayloads.TitlesView titles = data.titles();
            header.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.titles.slots", titles.passive().size(),
                    titles.limit()), EdenParchment.INK_MID));
            content.item(header);
            content.item(titles(screen, titles));
            return;
        }
        var filters = EdenParchment.tabs(List.of(Filter.values()),
                candidate -> !compact && candidate == Filter.SHOP
                        ? tr("for_sale") : tr("filter." + candidate.name().toLowerCase(Locale.ROOT)), filter, candidate -> {
                    filter = candidate;
                    screen.onWardrobeData();
                }, 36, "wardrobe/filter");
        filters.id(HubSpotlights.WARDROBE_FILTERS);
        if (!compact && categories.width() + filters.width() + 6 > width) {
            content.item(header);
            content.item(filters);
        } else {
            header.item(filters);
            content.item(header);
        }

        List<WardrobeItem> shown = new ArrayList<>();
        for (WardrobeItem item : category == Category.THEMES ? data.themes() : data.backgrounds()) {
            boolean owned = item.state() == WardrobeItem.OWNED || item.state() == WardrobeItem.WORN;
            // Only looks this client can draw (a resource pack may lack one).
            if (!known(item) || filter == Filter.OWNED && !owned || filter == Filter.SHOP && item.state() != WardrobeItem.FOR_SALE) {
                continue;
            }
            shown.add(item);
        }
        // Worn first, then owned, then for sale (cheapest first), then locked.
        shown.sort(Comparator.<WardrobeItem>comparingInt(item -> switch (item.state()) {
            case WardrobeItem.WORN -> 0;
            case WardrobeItem.OWNED -> 1;
            case WardrobeItem.FOR_SALE -> 2;
            default -> 3;
        }).thenComparingLong(WardrobeItem::price).thenComparing(item -> name(item).getString()));
        if (shown.isEmpty()) {
            content.item(EdenParchment.text(tr("empty." + filter.name().toLowerCase(Locale.ROOT)), EdenParchment.INK_DIM));
            return;
        }
        if (compact) {
            content.item(gallery(shown, width, true, item -> open(screen, data, item), item -> false));
        } else {
            content.item(browseLooks(screen, data, shown, width));
        }
    }

    private static Flex browseLooks(HubScreen screen, HubPayloads.WardrobeData data, List<WardrobeItem> shown, float width) {
        float detailWidth = Math.min(292, Math.max(184, width * 0.42f));
        Flex row = Flex.row().gap(6).alignItems(Align.STRETCH);
        row.sizing(Sizing.fill(), Sizing.expand());
        Flex detail = Flex.column().gap(5).padding(6);
        detail.sizing(Sizing.fixed(detailWidth), Sizing.fill());
        detail.background(EdenParchment.framed(EdenParchment.ROW_BG, EdenParchment.HAIRLINE));

        Category currentCategory = category;
        String selectedId = SELECTED_LOOKS.get(currentCategory);
        WardrobeItem selected = shown.stream().filter(item -> item.id().equals(selectedId)).findFirst().orElse(shown.get(0));
        Consumer<WardrobeItem> select = item -> {
            SELECTED_LOOKS.put(currentCategory, item.id());
            fillPreview(screen, data, item, detail, detailWidth - 12);
        };
        select.accept(selected);
        ScrollPanel gallery = gallery(shown, width - detailWidth - 6, false, select,
                item -> item.id().equals(SELECTED_LOOKS.get(currentCategory)));
        gallery.sizing(Sizing.expand(), Sizing.fill());
        row.item(gallery);
        row.item(detail);
        return row;
    }

    private static ScrollPanel gallery(List<WardrobeItem> shown, float width, boolean compact,
            Consumer<WardrobeItem> select, Predicate<WardrobeItem> selected) {
        float minCardWidth = compact ? CARD_MIN : 106;
        int columns = Math.max(compact ? 3 : 1, (int) ((width - LANE + GAP) / (minCardWidth + GAP)));
        float cardWidth = (width - LANE - GAP * (columns - 1)) / columns;
        float height = PICTURE_H + (compact ? 22 : 26);
        Grid grid = Grid.of(columns).gap(GAP, GAP).cell(cardWidth, height);
        for (WardrobeItem item : shown) {
            Card card = new Card(item, cardWidth, height, compact, () -> select.accept(item), () -> selected.test(item));
            if (item == shown.get(0)) {
                card.id(HubSpotlights.WARDROBE_FIRST);
            }
            grid.item(card);
        }
        String scrollKey = (compact ? "wardrobe/" : "wardrobe/browse/") + category;
        ScrollPanel panel = HubScroll.panel(scrollKey, width, 100, grid);
        panel.id(HubSpotlights.WARDROBE_GRID);
        panel.sizing(Sizing.fill(), Sizing.expand());
        return panel;
    }

    // ---------------------------------------------------------------- titles

    private static Component titleTr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.hub.titles." + key, args);
    }

    /**
     * The player's titles (1.3.134): each in its own look on a dark plate (as above the head), what it says and does,
     * and Show / Hide and the passive slot toggle. Shown first, then the slotted ones, then the rest in the
     * definitions' order. Titles this client has no definition for (removed from the server's files) aren't listed.
     */
    private static CanvasNode titles(HubScreen screen, HubPayloads.TitlesView view) {
        float width = HubScreen.innerWidth() - LANE;
        List<net.ledok.eden_ld.hub.title.TitleDefinition> owned = new ArrayList<>();
        for (var title : ClientTitles.definitions().values()) {
            if (view.owned().contains(title.id())) {
                owned.add(title);
            }
        }
        // Slotted ones in slot order (the view sends them so): past the slot limit they come last of them, as they
        // don't work (features review finding 12).
        owned.sort(Comparator.<net.ledok.eden_ld.hub.title.TitleDefinition>comparingInt(title ->
                        title.id().equals(view.active()) ? 0 : view.passive().contains(title.id()) ? 1 : 2)
                .thenComparingInt(title -> Math.max(0, view.passive().indexOf(title.id()))));
        if (owned.isEmpty()) {
            return EdenParchment.text(titleTr("empty"), EdenParchment.INK_DIM, (int) width);
        }
        Flex list = Flex.column().gap(4);
        boolean slotFree = view.passive().size() < view.limit();
        for (var title : owned) {
            list.item(titleRow(title, view, slotFree, width));
        }
        ScrollPanel panel = HubScroll.panel("wardrobe/titles", HubScreen.innerWidth(), 100, list);
        panel.sizing(Sizing.fill(), Sizing.expand());
        return panel;
    }

    private static Flex titleRow(net.ledok.eden_ld.hub.title.TitleDefinition title, HubPayloads.TitlesView view,
                                 boolean slotFree, float width) {
        String id = title.id();
        boolean shown = id.equals(view.active());
        int slotIndex = view.passive().indexOf(id);
        boolean slotted = slotIndex >= 0;
        // Past the slot limit (Prime ended with every slot full) the server gives it no effects: say so, not "in a
        // passive slot" (features review finding 12).
        boolean idle = slotIndex >= view.limit();
        Flex row = Flex.column().gap(3).padding(Insets.of(4, 6, 4, 6));
        row.sizing(Sizing.fixed(width), Sizing.content());
        row.background(EdenParchment.framed(EdenParchment.ROW_BG, shown ? EdenParchment.GOOD : EdenParchment.HAIRLINE));
        int textWidth = (int) width - 12;

        Flex top = Flex.row().gap(6).alignItems(Align.CENTER);
        top.sizing(Sizing.fill(), Sizing.content());
        Flex plate = Flex.row().padding(Insets.of(2, 4, 1, 4)).alignItems(Align.CENTER);
        plate.sizing(Sizing.content(), Sizing.content());
        plate.background(rect -> Shapes.roundRect(0, 0, rect.width(), rect.height(), 3).fill(0xC0000000));
        Component name = ClientTitles.render(id);
        plate.item(TextNode.of(name == null ? Component.literal(id) : name).color(0xFFFFFFFF).shadow(true));
        top.item(plate);
        top.spacer();
        if (shown || slotted) {
            top.item(EdenParchment.text(titleTr(shown ? "state.shown" : idle ? "state.passive_idle" : "state.passive"),
                    shown ? EdenParchment.GOOD : idle ? EdenParchment.INK_DIM : EdenParchment.ACCENT));
        }
        row.item(top);

        String description = ClientTitles.description(title);
        if (!description.isEmpty()) {
            row.item(EdenParchment.text(Component.literal(description), EdenParchment.INK_MID, textWidth));
        }
        row.item(EdenParchment.text(effects(titleTr("when_shown"), title.active()), EdenParchment.INK_DIM, textWidth));
        row.item(EdenParchment.text(effects(titleTr("when_passive"), title.passive()), EdenParchment.INK_DIM, textWidth));

        Flex buttons = Flex.row().gap(6).justify(Justify.END);
        buttons.sizing(Sizing.fill(), Sizing.content());
        buttons.item(EdenParchment.fitButton(titleTr(shown ? "hide" : "show"), 50, 14, () -> ClientPlayNetworking.send(
                new HubPayloads.TitleAction(HubPayloads.TitleAction.SHOW, shown ? "" : id))));
        Button slot = EdenParchment.fitButton(titleTr(slotted ? "slot_off" : "slot_on"), 60, 14, () ->
                ClientPlayNetworking.send(new HubPayloads.TitleAction(slotted ? HubPayloads.TitleAction.PASSIVE_OFF
                        : HubPayloads.TitleAction.PASSIVE_ON, id)));
        if (!slotted && (shown || !slotFree)) {
            slot.enabled(false);
            slot.tooltip(titleTr(shown ? "slot_shown" : "slot_full"));
        }
        buttons.item(slot);
        row.item(buttons);
        return row;
    }

    /** "When shown: +3 Block Interaction Range, +15% Max Health" (or "none"). */
    private static Component effects(Component label, List<net.ledok.eden_ld.hub.title.TitleDefinition.Effect> effects) {
        net.minecraft.network.chat.MutableComponent line = Component.empty().append(label).append(" ");
        if (effects.isEmpty()) {
            return line.append(titleTr("no_effects"));
        }
        for (int i = 0; i < effects.size(); i++) {
            if (i > 0) {
                line.append(", ");
            }
            line.append(effect(effects.get(i)));
        }
        return line;
    }

    private static Component effect(net.ledok.eden_ld.hub.title.TitleDefinition.Effect effect) {
        boolean percent = effect.operation() != net.ledok.eden_ld.hub.title.TitleDefinition.Operation.ADD_VALUE;
        double amount = percent ? effect.amount() * 100 : effect.amount();
        String number = new java.text.DecimalFormat("0.##", java.text.DecimalFormatSymbols.getInstance(Locale.ROOT))
                .format(amount);
        String sign = amount >= 0 ? "+" : "";
        ResourceLocation id = ResourceLocation.tryParse(effect.attribute());
        var attribute = id == null ? null : net.minecraft.core.registries.BuiltInRegistries.ATTRIBUTE.get(id);
        Component name = attribute == null ? Component.literal(effect.attribute())
                : Component.translatable(attribute.getDescriptionId());
        return Component.literal(sign + number + (percent ? "% " : " ")).append(name);
    }

    // ---------------------------------------------------------------- looks

    private static boolean themes() {
        return category == Category.THEMES;
    }

    @Nullable
    private static HubTheme theme(String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        return location == null ? null : HubThemes.get(location);
    }

    private static boolean known(WardrobeItem item) {
        return themes() ? theme(item.id()) != null : ProfileBackgrounds.get(item.id()) != null;
    }

    private static Component name(WardrobeItem item) {
        if (themes()) {
            HubTheme theme = theme(item.id());
            return theme == null ? Component.literal(item.id()) : theme.name();
        }
        ProfileBackgrounds.Background background = ProfileBackgrounds.get(item.id());
        return background == null ? Component.literal(item.id()) : background.name();
    }

    private static CanvasNode picture(WardrobeItem item, float w, float h, float dim) {
        if (themes()) {
            CanvasGroup group = new CanvasGroup();
            HubTheme theme = theme(item.id());
            if (theme != null) {
                group.add(ThemePreview.node(theme, w, h));
            }
            if (dim > 0) {
                group.add(Shapes.rect(0, 0, w, h).fill((int) (dim * 255) << 24));
            }
            return group;
        }
        return ProfileBackgrounds.thumbnail(item.id(), w, h, dim);
    }

    private static Component price(long price) {
        return Component.literal(price + " " + HubGlyphs.LC_TEXT);
    }

    private static Component state(WardrobeItem item, boolean compact) {
        return switch (item.state()) {
            case WardrobeItem.WORN -> tr(compact ? "worn" : "equipped");
            case WardrobeItem.OWNED -> tr("owned");
            case WardrobeItem.FOR_SALE -> compact ? price(item.price())
                    : tr("for_sale").copy().append(" · ").append(price(item.price()));
            default -> tr(compact ? "locked" : "locked_label");
        };
    }

    private static int stateColor(WardrobeItem item, boolean compact) {
        return switch (item.state()) {
            case WardrobeItem.WORN -> EdenParchment.GOOD;
            case WardrobeItem.OWNED -> compact ? EdenParchment.INK_DIM : EdenParchment.INK_MID;
            case WardrobeItem.FOR_SALE -> EdenParchment.ACCENT;
            default -> EdenParchment.INK_DIM;
        };
    }

    private static Flex framedPicture(WardrobeItem item, float width, float height) {
        Flex framed = Flex.column();
        framed.sizing(Sizing.fixed(width), Sizing.fixed(height));
        CanvasGroup preview = new CanvasGroup();
        preview.add(picture(item, width, height, 0));
        preview.add(Shapes.rect(0, 0, width, height).stroke(Stroke.of(EdenParchment.HAIRLINE, 1)));
        framed.item(preview);
        return framed;
    }

    private static void fillPreview(HubScreen screen, HubPayloads.WardrobeData data, WardrobeItem item, Flex detail, float width) {
        detail.clear();
        float mediaWidth = width - LANE;
        float mediaHeight = Math.min(mediaWidth * (themes() ? 0.42f : 0.54f), screen.canvas().height() * 0.33f);
        Flex summary = Flex.column().gap(4);
        summary.sizing(Sizing.fill(), Sizing.content());
        Component name = name(item);
        TextNode heading = EdenParchment.text(name, EdenParchment.INK, (int) mediaWidth).scale(1.1f).ellipsis(true);
        heading.tooltip(name);
        summary.item(heading);
        summary.item(framedPicture(item, mediaWidth, mediaHeight));
        summary.item(EdenParchment.text(state(item, false), stateColor(item, false), (int) mediaWidth));
        HubPayloads.HomeData home = HubState.homeData;
        if (data.economy() && home != null && home.hasEconomy() && item.price() > 0) {
            summary.item(EdenParchment.text(tr("balance", home.balance()), EdenParchment.INK_MID, (int) mediaWidth));
        }
        ScrollPanel preview = new ScrollPanel(width, 100, summary);
        preview.sizing(Sizing.fill(), Sizing.expand());
        detail.item(preview);

        List<Button> actions = lookActions(screen, data, item, () -> { }, false);
        if (!actions.isEmpty()) {
            float total = (actions.size() - 1) * 4;
            for (Button action : actions) {
                if (action.width() > width) {
                    action.resize(width, action.height());
                    action.secondary(Component.empty()).tooltipWhenCut(true);
                }
                total += action.width();
            }
            Flex buttons = total > width ? Flex.column().alignItems(Align.END) : Flex.row().justify(Justify.END);
            buttons.gap(4).sizing(Sizing.fill(), Sizing.content());
            actions.forEach(buttons::item);
            detail.item(buttons);
        }
    }

    // ---------------------------------------------------------------- dialogs

    /** The look big, with what can be done with it: wear, buy, gift. */
    private static void open(HubScreen screen, HubPayloads.WardrobeData data, WardrobeItem item) {
        Modal[] modal = new Modal[1];
        Flex dialog = Flex.column().gap(6).padding(Insets.of(8, 10, 8, 10));
        dialog.sizing(Sizing.fixed(300), Sizing.content());
        dialog.background(EdenParchment.panel());
        dialog.item(EdenParchment.text(name(item), EdenParchment.INK));
        float pictureH = themes() ? 110 : 140;
        dialog.item(framedPicture(item, 280, pictureH));
        dialog.item(EdenParchment.text(switch (item.state()) {
            case WardrobeItem.WORN -> tr("detail.worn");
            case WardrobeItem.OWNED -> tr("detail.owned");
            case WardrobeItem.FOR_SALE -> tr("detail.for_sale", item.price());
            default -> tr("detail.locked");
        }, EdenParchment.INK_MID, 280));
        HubPayloads.HomeData home = HubState.homeData;
        if (data.economy() && home != null && home.hasEconomy() && item.price() > 0) {
            dialog.item(EdenParchment.text(tr("balance", home.balance()), EdenParchment.INK_DIM, 280));
        }

        Flex buttons = Flex.row().gap(6).justify(Justify.END);
        buttons.sizing(Sizing.fill(), Sizing.content());
        Runnable close = () -> modal[0].close();
        lookActions(screen, data, item, close, true).forEach(buttons::item);
        buttons.item(EdenParchment.fitButton(Component.translatable("gui.eden_ld.hub.profile.close"), 50, 14, close));
        dialog.item(buttons);
        modal[0] = Modal.open(screen.canvas(), dialog);
        modal[0].closeOnClickOutside(true);
    }

    private static List<Button> lookActions(HubScreen screen, HubPayloads.WardrobeData data, WardrobeItem item,
            Runnable dismiss, boolean compact) {
        List<Button> buttons = new ArrayList<>();
        HubPayloads.HomeData home = HubState.homeData;
        String id = item.id();
        boolean theme = themes();
        int height = compact ? 14 : 16;
        if (item.state() == WardrobeItem.OWNED) {
            buttons.add(EdenParchment.fitButton(tr("wear"), 50, height, () -> {
                ClientPlayNetworking.send(theme ? new HubPayloads.ThemeSelect(id) : new HubPayloads.BackgroundSelect(id));
                dismiss.run();
            }));
        } else if (item.state() == WardrobeItem.WORN && !theme) {
            buttons.add(EdenParchment.fitButton(tr("take_off"), 50, height, () -> {
                ClientPlayNetworking.send(new HubPayloads.BackgroundSelect(""));
                dismiss.run();
            }));
        }
        if (item.state() == WardrobeItem.FOR_SALE && data.economy()) {
            boolean affordable = home == null || !home.hasEconomy() || home.balance() >= item.price();
            Button buy = EdenParchment.fitButton(tr("buy", item.price()), 60, height, () -> {
                ClientPlayNetworking.send(new HubPayloads.LookBuy(theme, id));
                ClientPlayNetworking.send(HubPayloads.HomeDataRequest.INSTANCE);
                dismiss.run();
            });
            buy.enabled(affordable);
            buttons.add(buy);
        }
        if (!compact && !buttons.isEmpty()) {
            buttons.getFirst().style(EdenParchment.TAB_ACTIVE);
        }
        if (item.price() > 0 && data.economy() && item.state() != WardrobeItem.LOCKED) {
            buttons.add(EdenParchment.fitButton(tr("gift"), 50, height, () -> {
                dismiss.run();
                gift(screen, item);
            }));
        }
        return buttons;
    }

    /** Gift it: to whom, an optional note, the price; the server checks, charges and sends. */
    private static void gift(HubScreen screen, WardrobeItem item) {
        Modal[] modal = new Modal[1];
        Flex dialog = Flex.column().gap(6).padding(Insets.of(8, 10, 8, 10));
        dialog.sizing(Sizing.fixed(260), Sizing.content());
        dialog.background(EdenParchment.panel());
        dialog.item(EdenParchment.text(tr("gift_title", name(item)), EdenParchment.INK, 240));
        dialog.item(EdenParchment.text(tr("gift_to"), EdenParchment.INK_MID));
        TextField recipient = new TextField(240, "", text -> { });
        recipient.hint(tr("gift_to_hint").getString());
        recipient.maxLength(16);
        dialog.item(recipient);
        dialog.item(EdenParchment.text(tr("gift_note"), EdenParchment.INK_MID));
        TextField note = new TextField(240, "", text -> { });
        note.hint(tr("gift_note_hint").getString());
        note.maxLength(120);
        dialog.item(note);
        dialog.item(EdenParchment.text(tr("gift_cost", item.price()), EdenParchment.INK_DIM, 240));
        Flex buttons = Flex.row().gap(6).justify(Justify.END);
        buttons.sizing(Sizing.fill(), Sizing.content());
        boolean theme = themes();
        Runnable send = () -> {
            String to = recipient.text().strip();
            if (to.isEmpty()) {
                return;
            }
            ClientPlayNetworking.send(new HubPayloads.LookGift(theme, item.id(), to, note.text()));
            ClientPlayNetworking.send(HubPayloads.HomeDataRequest.INSTANCE);
            modal[0].close();
        };
        recipient.onSubmit(send);
        buttons.item(EdenParchment.fitButton(tr("gift_send"), 60, 14, send));
        buttons.item(EdenParchment.fitButton(Component.translatable("gui.eden_ld.hub.profile.close"), 50, 14,
                () -> modal[0].close()));
        dialog.item(buttons);
        modal[0] = Modal.open(screen.canvas(), dialog);
        modal[0].closeOnClickOutside(true);
    }

    /** One look with a thumbnail, its name and its ownership status. */
    private static final class Card extends Widget {
        private final WardrobeItem item;
        private final boolean compact;
        private final Runnable select;
        private final BooleanSupplier selected;

        Card(WardrobeItem item, float width, float height, boolean compact, Runnable select, BooleanSupplier selected) {
            super(width, height);
            this.item = item;
            this.compact = compact;
            this.select = select;
            this.selected = selected;
            sizing(Sizing.fixed(width), Sizing.fixed(height));
            tooltip(() -> List.of(name(item), state(item, compact)));
            bind(selected::getAsBoolean);
        }

        @Override
        protected void rebuild() {
            boolean worn = item.state() == WardrobeItem.WORN;
            boolean locked = item.state() == WardrobeItem.LOCKED || compact && item.state() == WardrobeItem.FOR_SALE;
            boolean active = selected.getAsBoolean();
            add(Shapes.rect(0, 0, width, height).fill(EdenParchment.ROW_BG));
            add(picture(item, width - 4, PICTURE_H, locked ? 0.35f : 0).at(2, 2));
            int frame = focused || active ? EdenParchment.ACCENT
                    : worn ? EdenParchment.GOOD : hovered ? EdenParchment.ACCENT : EdenParchment.HAIRLINE;
            add(Shapes.rect(0.5f, 0.5f, width - 1, height - 1).stroke(Stroke.of(frame, active || worn ? 2 : 1)));

            Component stateText = state(item, compact);
            if (!compact) {
                add(EdenParchment.text(name(item), EdenParchment.INK, (int) (width - 8))
                        .at(4, PICTURE_H + 4).ellipsis(true));
                add(EdenParchment.text(stateText, stateColor(item, false), (int) (width - 8))
                        .at(4, PICTURE_H + 15).ellipsis(true));
                return;
            }
            // The state keeps what it needs (up to 40%); the name gets the rest of the line.
            int stateWidth = Math.min((int) (width * 0.4f), net.minecraft.client.Minecraft.getInstance().font.width(stateText));
            add(TextNode.of(name(item)).at(4, PICTURE_H + 6).maxWidth((int) (width - 8 - stateWidth - 4)).ellipsis(true)
                    .color(EdenParchment.INK).shadow(EdenParchment.TEXT_SHADOW));
            add(TextNode.of(stateText).at(width - 4, PICTURE_H + 6).align(TextNode.Align.RIGHT)
                    .maxWidth(stateWidth).ellipsis(true).color(stateColor(item, true)).shadow(EdenParchment.TEXT_SHADOW));
        }

        @Override
        public boolean onMouseDown(float x, float y, int button) {
            if (button != 0) {
                return false;
            }
            showDetails();
            return true;
        }

        @Override
        public boolean focusable() {
            return true;
        }

        @Override
        public boolean onKeyPressed(int key, int scanCode, int modifiers) {
            if (focusable() && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE)) {
                showDetails();
                return true;
            }
            return false;
        }

        private void showDetails() {
            UiSounds.click();
            select.run();
        }

        @Override
        public Cursor cursor() {
            return Cursor.HAND;
        }
    }
}
