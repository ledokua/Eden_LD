package net.ledok.eden_ld.client.hub;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.ledok.eden_ld.client.ScrollFocus;
import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.vectorlib.client.canvas.CanvasNode;
import net.ledok.vectorlib.client.canvas.ImageNode;
import net.ledok.vectorlib.client.canvas.Rect;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.CanvasGroup;
import net.ledok.vectorlib.client.canvas.VectorCanvas;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Grid;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Justify;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.presentation.CanvasScreen;
import net.ledok.vectorlib.client.presentation.Placement;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.canvas.widget.Label;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The hub shell: navigation above the open page. Reopens on the tab the
 * player last used this session ({@link HubState#lastTab}); Home after a fresh join.
 * <p>
 * The player can drag the panel's sides and bottom to resize the hub, or maximize it from the tab
 * row; the size is kept on this computer ({@link HubWindow}). Tabs build at {@link #innerWidth()} and
 * are rebuilt when it changes.
 */
public class HubScreen extends CanvasScreen {

    /** The hub's smallest size, and its size until the player resizes it. */
    static final float MIN_WIDTH = 440;
    static final float MIN_HEIGHT = 292;
    private static final float TAB_HEIGHT = 19;
    private static final float COMPACT_MIN_HEIGHT = 262;
    private static final float COMPACT_TAB_HEIGHT = 20;
    private static final float COMPACT_ACTIVE_HEIGHT = 24;
    private static final float NAV_GAP = 4;
    private static final Insets NAV_PADDING = Insets.of(7, 12, 6, 12);
    private static final List<HubTab> NAVIGATION = List.of(
            HubTab.HOME, HubTab.ACTIVITIES, HubTab.DAILIES, HubTab.WAYSTONES, HubTab.KITS, HubTab.MAIL,
            HubTab.FRIENDS, HubTab.PARTY, HubTab.GUILD, HubTab.PROFILE, HubTab.WARDROBE, HubTab.REPORTS);
    private static final Insets PAGE_PADDING = Insets.of(8, 12, 10, 12);
    /** While a resize drag runs, the open tab rebuilds at most this often. */
    private static final long RELAYOUT_MS = 60;

    /** The open tab's width: the page's inner width at the hub's current size. */
    private static float innerWidth = MIN_WIDTH - PAGE_PADDING.horizontal();

    private final Flex root;
    private final Flex navigation;
    private float navigationHeight;
    private final Flex content;
    /** The panel around the open tab: its title on top, then {@link #content}. */
    private final Flex page;
    /** The page heading and any action belonging to the open tab. */
    private final Flex pageTitle;
    /** The tab content was built once (the first size is known); later sizes rebuild it. */
    private boolean built;
    private boolean layoutChangePending;
    private boolean relayoutPending;
    /** The pending rebuild comes from a drag still going on (a split divider): keep it to a few a second. */
    private boolean relayoutLive;
    private long lastRelayout;
    /** The theme's decorations, behind and in front of the hub (may reach outside the canvas). */
    private final net.ledok.vectorlib.client.canvas.CanvasGroup decorationsBehind = new net.ledok.vectorlib.client.canvas.CanvasGroup();
    private final net.ledok.vectorlib.client.canvas.CanvasGroup decorationsFront = new net.ledok.vectorlib.client.canvas.CanvasGroup();
    /** Hover cards (a friend's mini profile): over everything, never clickable. */
    private final net.ledok.vectorlib.client.canvas.CanvasGroup hoverLayer = new net.ledok.vectorlib.client.canvas.CanvasGroup();
    /** Opened from the inventory: closing the hub goes back there (else back to the game). */
    private final boolean backToInventory;

    /**
     * Opens the hub. From the inventory (its hub button, {@link InventoryHubButton}) the inventory closes
     * first, as E closes it — its crafting grid and held item go back, and nothing of it stays open behind
     * the hub for EMI to draw on — and closing the hub goes back to it. From the game (the key) closing the
     * hub goes back to the game. Opened again over itself (the server asking for a tab), it keeps where it
     * goes back to.
     */
    public static void open() {
        Minecraft minecraft = Minecraft.getInstance();
        open(minecraft.screen instanceof HubScreen hub ? hub.backToInventory
                : minecraft.screen instanceof InventoryScreen && closeInventory(minecraft));
    }

    static void open(boolean backToInventory) {
        Minecraft.getInstance().setScreen(new HubScreen(backToInventory));
    }

    /** Opens on a player's profile (the chat's message menu); the player's own for themselves. */
    public static void openProfileOf(java.util.UUID target) {
        Minecraft mc = Minecraft.getInstance();
        HubState.profileTarget = mc.player != null && target.equals(mc.player.getUUID()) ? null : target;
        forgetOtherProfile();
        HubState.lastTab = HubTab.PROFILE;
        open();
    }

    /** Opens on a tab by name ("profile" = the player's own profile); "" = the last one used. */
    public static void open(String tab) {
        selectTab(tab);
        open();
    }

    /** Opens on a tab by name; closing it goes back to the inventory or the game. */
    static void open(String tab, boolean backToInventory) {
        selectTab(tab);
        open(backToInventory);
    }

    private static void selectTab(String tab) {
        // "reports:<name>" (/report <player>): the «Звернення» form as a complaint about them.
        if (tab.startsWith("reports:")) {
            ReportsTab.preselect(tab.substring("reports:".length()));
            tab = "reports";
        }
        for (HubTab candidate : HubTab.values()) {
            if (candidate.name().equalsIgnoreCase(tab)) {
                if (candidate == HubTab.PROFILE) {
                    HubState.profileTarget = null;
                }
                HubState.lastTab = candidate;
            }
        }
    }

    /** The server closes the player's inventory as it does for E; the hub's {@code setScreen} then removes its screen. */
    private static boolean closeInventory(Minecraft minecraft) {
        LocalPlayer player = minecraft.player;
        if (player != null) {
            player.connection.send(new ServerboundContainerClosePacket(player.containerMenu.containerId));
        }
        return true;
    }

    boolean backToInventory() {
        return backToInventory;
    }

    private HubScreen(boolean backToInventory) {
        super(Component.translatable("gui.eden_ld.hub.title"),
                VectorCanvas.create(MIN_WIDTH, minHeight()), Placement.Screen.center());
        this.backToInventory = backToInventory;
        // The hub's own language (Settings → Visual) before anything is built.
        HubLanguage.apply();
        canvas().theme(EdenParchment.THEME);
        // The panel's sides and bottom resize it (the tab row's top stays clickable); a theme's
        // decorations may run off the window's edge rather than shrink every theme's text.
        configureSize();
        windowMargin(Insets.of(4));
        resizeEdges(EDGE_LEFT | EDGE_RIGHT | EDGE_BOTTOM);
        maximized(HubWindow.maximized());

        navigation = Flex.column();
        navigation.sizing(Sizing.fill(), Sizing.content());
        navigation.id(HubSpotlights.TABS);

        // The page: the open tab's name as a title, then the tab's own content.
        page = Flex.column().gap(5).padding(PAGE_PADDING);
        page.sizing(Sizing.fill(), Sizing.expand());
        page.id(HubSpotlights.PAGE);
        pageTitle = Flex.row().gap(6).alignItems(Align.CENTER);
        pageTitle.sizing(Sizing.fill(), Sizing.content());
        page.item(pageTitle);
        content = Flex.column().gap(6);
        content.sizing(Sizing.fill(), Sizing.expand());
        page.item(content);

        root = Flex.column();
        // Pin the root to the canvas: a content-sized root arranges at its measured
        // (smaller) size and the panel ends up off-center inside the canvas.
        root.sizing(Sizing.fill(), Sizing.fill());
        root.item(navigation);
        root.item(page);
        updatePanelStyle();
        decorationsBehind.pickable(false);
        decorationsFront.pickable(false);
        canvas().add(decorationsBehind);
        canvas().add(root);
        canvas().add(decorationsFront);
        hoverLayer.pickable(false);
        canvas().add(hoverLayer);
        // The tabs are built on the first init(), once the hub's size on this window is known.
    }

    private static float minHeight() {
        return HubWindow.compact() ? COMPACT_MIN_HEIGHT : MIN_HEIGHT;
    }

    private void configureSize() {
        resizable(MIN_WIDTH, minHeight());
        if (HubWindow.width() > 0 && HubWindow.height() > 0) {
            canvasSize(HubWindow.width(), HubWindow.height());
        } else {
            // Set the default explicitly when switching layouts on an already sized canvas.
            canvasSize(MIN_WIDTH, minHeight());
        }
    }

    void setCompactLayout(boolean compact) {
        if (HubWindow.compact() != compact) {
            HubWindow.setCompact(compact);
            layoutChangePending = true;
        }
    }

    @Override
    protected void init() {
        // Back from a screen of its own (the game's language came back when the hub was left).
        HubLanguage.apply();
        // Sizes the canvas for this window (the saved size, maximized, or scaled down to fit when the GUI
        // scale leaves less room than the smallest hub — at GUI scale 4 a 1080p window is 270 GUI px tall).
        super.init();
    }

    /** The open tab's width at the hub's current size (416 at the smallest). */
    static float innerWidth() {
        return innerWidth;
    }

    @Override
    protected void onCanvasResized(float width, float height) {
        innerWidth = width - PAGE_PADDING.horizontal();
        decorate();
        if (!built) {
            built = true;
            select(HubState.lastTab);
            requestHomeData();
            return;
        }
        rebuildNavigation();
        relayoutPending = true;
    }

    @Override
    protected void onResizeFinished(float width, float height, boolean maximized) {
        HubWindow.save(chosenWidth(), chosenHeight(), maximized);
        relayoutPending = true;
        rebuildNavigation();
    }

    @Override
    protected void onCanvasFrame(float partialTick) {
        if (layoutChangePending) {
            layoutChangePending = false;
            updatePanelStyle();
            buildPageTitle(HubState.lastTab);
            configureSize();
            super.init();
            rebuildNavigation();
            decorate();
        }
        // A drag resizes every frame: the open tab follows a few times a second, and once more on release.
        long now = System.currentTimeMillis();
        if (relayoutPending && (!(isResizing() || relayoutLive) || now - lastRelayout >= RELAYOUT_MS)) {
            relayoutPending = false;
            relayoutLive = false;
            lastRelayout = now;
            relayout();
        }
    }

    /**
     * Rebuild the open tab at its current size on the next frame — throttled while {@code live} (a divider
     * still being dragged), right away otherwise.
     */
    void relayoutSoon(boolean live) {
        relayoutPending = true;
        relayoutLive = live;
    }

    /**
     * Two panes side by side with a divider the player drags; the left one keeps its size when the hub
     * resizes and the tab rebuilds as the divider moves. {@code key} keeps the divider for the session.
     * Lay the panes out at {@code split.sizesFor(width)}.
     */
    net.ledok.vectorlib.client.canvas.widget.SplitView splitLeft(String key, float first, float minFirst,
                                                                  float minSecond, float gap) {
        return split(net.ledok.vectorlib.client.canvas.widget.SplitView.row().first(first), key, minFirst, minSecond, gap);
    }

    /** As {@link #splitLeft}, but the right pane keeps its size. */
    net.ledok.vectorlib.client.canvas.widget.SplitView splitRight(String key, float second, float minFirst,
                                                                   float minSecond, float gap) {
        return split(net.ledok.vectorlib.client.canvas.widget.SplitView.row().second(second), key, minFirst, minSecond, gap);
    }

    /**
     * A window over the hub in the theme's look: panel background, a row-styled title bar, kept on the
     * panel below the tab row (the tabs stay clickable). {@code key} keeps its place and size for the session.
     */
    net.ledok.vectorlib.client.canvas.widget.Window window(Component title, float width, float height, String key) {
        var canvas = canvas();
        return new net.ledok.vectorlib.client.canvas.widget.Window(title, width, height)
                .minSize(160, 90)
                .background(EdenParchment.panel())
                .titleBackground(EdenParchment.framed(EdenParchment.ROW_BG, EdenParchment.HAIRLINE))
                // More room at the bottom on themes whose tiled border art is thick.
                .border(Insets.of(7, 8, EdenParchment.tileEdges() ? 11 : 7, 8))
                .area(() -> new Rect(0, navigationHeight, canvas.width(), canvas.height() - navigationHeight))
                .remember("eden_ld/" + key);
    }

    /** Sets up any split the same way (minimums, divider, remembered, rebuilding the tab as it moves). */
    net.ledok.vectorlib.client.canvas.widget.SplitView split(net.ledok.vectorlib.client.canvas.widget.SplitView split,
                                                             String key, float minFirst, float minSecond, float gap) {
        split.min(minFirst, minSecond).divider(gap).remember("eden_ld/" + key)
                .onMove(size -> relayoutSoon(true))
                .onRelease(() -> relayoutSoon(false));
        split.sizing(Sizing.fill(), Sizing.expand());
        return split;
    }

    /**
     * The resize grip on the parchment just inside the frame's corner (the frame's dark border would hide
     * it), in the theme's line color.
     */
    @Override
    protected void drawResizeGrip(net.minecraft.client.gui.GuiGraphics graphics, float right, float bottom) {
        int inset = EdenParchment.tileEdges() ? 9 : 6;
        int r = (int) Math.floor(right) - inset, b = (int) Math.floor(bottom) - inset;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3 - row; col++) {
                int x = r - col * 2, y = b - row * 2;
                graphics.fill(x, y, x + 1, y + 1, EdenParchment.HAIRLINE);
            }
        }
    }

    /** Rebuilds the open tab at the new size from the data it already has (no new requests). */
    private void relayout() {
        refill(this::buildOpenTab);
        // The help window's ▶ follows the sub-tab or filter just shown.
        HubHelp.refreshTour();
    }

    /** The open tab from the data it already has (no new requests). */
    private void buildOpenTab() {
        content.id(HubSpotlights.page(HubState.lastTab));
        switch (HubState.lastTab) {
            case HOME -> buildHome();
            case PROFILE -> ProfileTab.build(this, content);
            case PARTY -> PartyTab.build(this, content);
            case GUILD -> GuildTab.build(this, content);
            case FRIENDS -> FriendsTab.build(this, content);
            case MAIL -> MailTab.build(this, content);
            case DAILIES -> DailiesTab.build(this, content);
            case KITS -> KitsTab.build(this, content);
            case REPORTS -> ReportsTab.build(this, content);
            case WAYSTONES -> WaystonesTab.build(this, content);
            case ACTIVITIES -> ActivitiesTab.build(this, content);
            case WARDROBE -> WardrobeTab.build(this, content);
            case SETTINGS -> SettingsTab.build(this, content);
            default -> fillContent();
        }
    }

    /**
     * Rebuilds the open page with {@code build}, keeping the text field the player is typing in focused, with its
     * cursor (report #40: a push from the server — someone joining or leaving, a chat line, a settings echo —
     * rebuilt the page and cut the typing off). Every page rebuild goes through here.
     */
    private void refill(Runnable build) {
        TypingKeeper.Snapshot typing = TypingKeeper.take(input() != null ? input().focusedNode() : null, content);
        content.clear();
        shownNames.clear();
        boolean wasFilling = filling;
        filling = true;
        try {
            build.run();
        } finally {
            filling = wasFilling;
        }
        TypingKeeper.restore(typing, canvas(), content);
    }

    /** The title-bar button that maximizes the hub or restores the player's size. */
    private void addMaximizeButton(Flex toolbar, List<CanvasNode> controls) {
        if (!canGrow()) {
            return;
        }
        boolean max = maximized();
        HubIconButton button = new HubIconButton(max ? "tab_restore" : "tab_maximize", max ? "❐" : "□", 24,
                HubWindow.compact() ? COMPACT_TAB_HEIGHT : TAB_HEIGHT,
                Component.translatable(max ? "gui.eden_ld.hub.restore" : "gui.eden_ld.hub.maximize"),
                () -> maximized(!maximized()));
        button.id(HubSpotlights.MAXIMIZE);
        addNavigationControl(toolbar, controls, button);
    }

    @Override
    public void tick() {
        super.tick();
        if (HubState.lastTab == HubTab.WAYSTONES) {
            WaystonesTab.tick(this);
        } else if (HubState.lastTab == HubTab.DAILIES) {
            DailiesTab.tick();
        } else if (HubState.lastTab == HubTab.KITS) {
            KitsTab.tick(this);
        } else if (HubState.lastTab == HubTab.GUILD && HubState.guildView == GuildView.QUESTS) {
            GuildQuestsView.tick();
        } else if (HubState.lastTab == HubTab.ACTIVITIES && ActivitiesTab.showingDuels()) {
            DuelsTab.tick();
        } else if (HubState.lastTab == HubTab.ACTIVITIES && ActivitiesTab.showingWagers()) {
            WagersTab.tick();
        }
    }

    /** Back where the hub was opened from: the inventory (its hub button) or the game. */
    @Override
    public void onClose() {
        if (backToInventory && minecraft != null && minecraft.player != null) {
            // As E opens it (in creative it becomes the creative inventory).
            minecraft.setScreen(new InventoryScreen(minecraft.player));
            return;
        }
        super.onClose();
    }

    @Override
    public void removed() {
        super.removed();
        HubLanguage.restore();
        closeBankView();
        if (HubState.lastTab == HubTab.ACTIVITIES && ActivitiesTab.showingDuels()) {
            DuelsTab.left();
        }
        // Also when one of Duels' stake screens replaced the hub: it stops pushing the wager pages.
        if (HubState.lastTab == HubTab.ACTIVITIES && ActivitiesTab.showingWagers()) {
            WagersTab.left();
        }
        net.ledok.eden_ld.client.chat.GifViewer.close();
        // The hub closing (or replaced): a hosted lobby's menu closes; a lobby opening again comes back through Arenas.
        LobbyBrowser.closeHosted();
    }

    // A [GIF] or [Sticker] clicked in party or guild chat opens the chat's viewer over the hub.

    @Override
    public void render(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        dimAroundDialog(graphics);
        if (net.ledok.eden_ld.client.chat.GifViewer.isOpen()) {
            graphics.pose().pushPose();
            graphics.pose().translate(0, 0, 500);
            net.ledok.eden_ld.client.chat.GifViewer.render(graphics, font, width, height, mouseX, mouseY);
            graphics.pose().popPose();
        }
    }

    /**
     * A dialog's scrim covers only the hub's canvas, which left its empty tab-row corner as a dark
     * slab over the world: dim the rest of the screen the same way, so everything darkens evenly.
     */
    private void dimAroundDialog(net.minecraft.client.gui.GuiGraphics graphics) {
        // Follows the dialog's own fade-in, so the two halves of the dim never differ.
        float opacity = canvas().popups().children().stream()
                .filter(node -> node instanceof net.ledok.vectorlib.client.canvas.widget.Modal)
                .map(net.ledok.vectorlib.client.canvas.CanvasNode::opacity).max(Float::compare).orElse(0f);
        if (opacity <= 0) {
            return;
        }
        float scale = placement.scale();
        float[] topLeft = placement.resolve(width, height, canvas().width(), canvas().height());
        int x0 = Math.round(topLeft[0]);
        int y0 = Math.round(topLeft[1]);
        int x1 = Math.round(topLeft[0] + canvas().width() * scale);
        int y1 = Math.round(topLeft[1] + canvas().height() * scale);
        int color = Math.round(0x88 * opacity) << 24;
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 400);
        graphics.fill(0, 0, width, y0, color);
        graphics.fill(0, y1, width, height, color);
        graphics.fill(0, y0, x0, y1, color);
        graphics.fill(x1, y0, width, y1, color);
        graphics.pose().popPose();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (net.ledok.eden_ld.client.chat.GifViewer.click(this, mouseX, mouseY)) {
            return true;
        }
        boolean used = super.mouseClicked(mouseX, mouseY, button);
        // A hosted lobby hears every click (its invite list closes on a click outside it).
        float[] at = toCanvas(mouseX, mouseY);
        LobbyBrowser.clicked(at[0], at[1]);
        return used;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE && net.ledok.eden_ld.client.chat.GifViewer.isOpen()) {
            net.ledok.eden_ld.client.chat.GifViewer.close();
            return true;
        }
        // Tab in a party/guild chat field completes "@name" instead of moving the focus.
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_TAB && modifiers == 0 && !canvas().hasPopup()
                && ChatMentions.tab(this)) {
            return true;
        }
        if (super.keyPressed(keyCode, scanCode, modifiers)) {
            if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_TAB) {
                ScrollFocus.reveal(input().focusedNode());
            }
            return true;
        }
        // Keys the canvas didn't take go to a hosted lobby (never Esc: that closed the hub above).
        return keyCode != org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE && LobbyBrowser.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char c, int modifiers) {
        return super.charTyped(c, modifiers) || LobbyBrowser.charTyped(c, modifiers);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        if (!super.shouldCloseOnEsc()) {
            return false;
        }
        if (HubState.lastTab == HubTab.ACTIVITIES && LobbyBrowser.panelOpen()) {
            LobbyBrowser.closePanel(this);
            return false;
        }
        if (HubState.lastTab == HubTab.REPORTS && ReportsTab.backToList(this)) {
            return false;
        }
        return true;
    }

    /** Tells the server the bank isn't on screen any more (it stops pushing bank updates). */
    private static void closeBankView() {
        if (HubState.lastTab == HubTab.GUILD && HubState.guildView == GuildView.BANK) {
            ClientPlayNetworking.send(new HubPayloads.BankView(HubPayloads.BankView.CLOSED));
            GuildBankView.closeLog();
        }
    }

    private void select(HubTab tab) {
        if (tab != HubState.lastTab) {
            // Another tab: the field being typed in is left, not carried over to a look-alike there (TypingKeeper).
            if (input() != null && TypingKeeper.take(input().focusedNode(), content) != null) {
                canvas().focus(null);
            }
            closeBankView();
            if (HubState.lastTab == HubTab.ACTIVITIES) {
                // A hosted lobby's menu closes when the player leaves the tab (the lobby keeps running).
                LobbyBrowser.closeHosted();
            }
            if (tab == HubTab.ACTIVITIES) {
                ActivitiesTab.entered();
            }
            if (HubState.lastTab == HubTab.ACTIVITIES && ActivitiesTab.showingDuels()) {
                DuelsTab.left();
            }
            if (HubState.lastTab == HubTab.ACTIVITIES && ActivitiesTab.showingWagers()) {
                WagersTab.left();
            }
        }
        if (!available(tab)) {
            tab = HubTab.HOME;
        }
        HubState.lastTab = tab;
        HubNotifications.markSeen(tab);
        rebuildNavigation();
        rebuildContent();
        HubHelp.follow(this, tab);
    }

    private void rebuildNavigation() {
        CanvasNode focused = input().focusedNode();
        String focusedId = focused == null ? null : focused.id();
        List<CanvasNode> controls = new ArrayList<>();
        navigation.clear();
        boolean compact = HubWindow.compact();
        navigation.padding(compact ? Insets.ZERO : NAV_PADDING).gap(compact ? 0 : NAV_GAP);
        if (compact) {
            buildCompactNavigation(controls);
        } else {
            buildLabeledNavigation(controls);
        }
        navigationHeight = navigation.measure(canvas().width(), -1)[1];
        resizeFrame(Insets.of(navigationHeight, 0, 0, 0));
        if (focusedId != null) {
            controls.stream().filter(node -> Objects.equals(focusedId, node.id())).findFirst().ifPresent(canvas()::focus);
        }
    }

    private void buildCompactNavigation(List<CanvasNode> controls) {
        Flex row = Flex.row().alignItems(Align.END);
        row.sizing(Sizing.fill(), Sizing.fixed(COMPACT_ACTIVE_HEIGHT));
        HubTab active = HubState.lastTab;
        for (HubTab candidate : HubTab.values()) {
            if (candidate != HubTab.SETTINGS && available(candidate)) {
                addNavigationControl(row, controls, tabButton(candidate, active));
            }
        }
        row.spacer();
        addMaximizeButton(row, controls);
        HubIconButton help = new HubIconButton("tab_help", "?", 24, COMPACT_TAB_HEIGHT,
                Component.translatable("gui.eden_ld.hub.help.button"), () -> HubHelp.open(this, HubState.lastTab));
        help.id(HubSpotlights.HELP);
        addNavigationControl(row, controls, help);
        addNavigationControl(row, controls, tabButton(HubTab.SETTINGS, active));
        addCloseButton(row, controls, COMPACT_TAB_HEIGHT);
        navigation.item(row);
    }

    private void buildLabeledNavigation(List<CanvasNode> controls) {
        Flex toolbar = navigationRow();
        toolbar.item(EdenParchment.text(getTitle(), EdenParchment.INK).scale(1.18f));
        toolbar.spacer();
        HubTab active = HubState.lastTab;
        if (available(HubTab.MODERATION)) {
            addNavigationControl(toolbar, controls, tabButton(HubTab.MODERATION, active));
        }
        addNavigationControl(toolbar, controls, tabButton(HubTab.SETTINGS, active));
        Button help = EdenParchment.fitButton(Component.translatable("gui.eden_ld.hub.help.label"), 34, TAB_HEIGHT,
                () -> HubHelp.open(this, HubState.lastTab));
        help.id(HubSpotlights.HELP);
        help.tooltip(Component.translatable("gui.eden_ld.hub.help.button"));
        addNavigationControl(toolbar, controls, help);
        addMaximizeButton(toolbar, controls);
        addCloseButton(toolbar, controls, TAB_HEIGHT);
        navigation.item(toolbar);

        List<TabBookmark> bookmarks = new ArrayList<>();
        for (HubTab candidate : NAVIGATION) {
            if (available(candidate)) {
                bookmarks.add(tabButton(candidate, active));
            }
        }
        float width = canvas().width() - NAV_PADDING.horizontal();
        int split = balancedNavigationSplit(bookmarks, width);
        float remaining = width;
        Flex row = navigationRow();
        navigation.item(row);
        for (int i = 0; i < bookmarks.size(); i++) {
            TabBookmark bookmark = bookmarks.get(i);
            if (i == split || (bookmark.width() > remaining && !row.children().isEmpty())) {
                row = navigationRow();
                navigation.item(row);
                remaining = width;
            }
            addNavigationControl(row, controls, bookmark);
            remaining -= bookmark.width() + NAV_GAP;
        }
        navigation.item(EdenParchment.hairline());
    }

    private void addCloseButton(Flex row, List<CanvasNode> controls, float height) {
        HubIconButton close = new HubIconButton("close_clear", "✖", 24, height,
                Component.translatable("gui.eden_ld.hub.close"), this::onClose);
        close.id(HubSpotlights.CLOSE);
        addNavigationControl(row, controls, close);
    }

    /** Balance two rows when both fit, so a wide hub does not leave a single tab on the second row. */
    private static int balancedNavigationSplit(List<TabBookmark> bookmarks, float width) {
        float total = (bookmarks.size() - 1) * NAV_GAP;
        for (TabBookmark bookmark : bookmarks) {
            total += bookmark.width();
        }
        if (total <= width) {
            return -1;
        }
        float first = -NAV_GAP;
        float best = Float.MAX_VALUE;
        int split = -1;
        for (int i = 0; i < bookmarks.size() - 1; i++) {
            first += bookmarks.get(i).width() + NAV_GAP;
            float second = total - first - NAV_GAP;
            float difference = Math.abs(first - second);
            if (first <= width && second <= width && difference < best) {
                split = i + 1;
                best = difference;
            }
        }
        return split;
    }

    private static Flex navigationRow() {
        Flex row = Flex.row().gap(NAV_GAP).alignItems(Align.CENTER);
        row.sizing(Sizing.fill(), Sizing.fixed(TAB_HEIGHT));
        return row;
    }

    private static void addNavigationControl(Flex row, List<CanvasNode> controls, CanvasNode node) {
        row.item(node);
        controls.add(node);
    }

    /**
     * Whether the hub shows this tab to the player now (optional mods present, staff for Moderation): the free-cursor
     * shortcut bar (1.3.147) offers only these.
     */
    public static boolean tabAvailable(HubTab tab) {
        return tab.implemented && available(tab);
    }

    /** Tabs backed by optional mods hide until the server confirms the mod is present. */
    private static boolean available(HubTab tab) {
        return switch (tab) {
            case FRIENDS -> HubState.friendsAvailable();
            case WAYSTONES -> HubState.waystonesAvailable();
            case MAIL -> HubState.mailData != null;
            case KITS -> HubState.kitsData != null;
            // Only where the server knows the tab (1.3.83+).
            case REPORTS -> ClientPlayNetworking.canSend(HubPayloads.ReportsRequest.TYPE);
            case MODERATION -> HubState.homeData != null
                    && (HubState.homeData.staff() & HubPayloads.HomeData.STAFF_MODERATION) != 0;
            default -> true;
        };
    }

    /** Keeps the same spotlight and tab action in every navigation row. */
    private TabBookmark tabButton(HubTab candidate, HubTab active) {
        boolean isActive = candidate == active;
        boolean compact = HubWindow.compact();
        float height = compact ? (isActive ? COMPACT_ACTIVE_HEIGHT : COMPACT_TAB_HEIGHT) : TAB_HEIGHT;
        TabBookmark bookmark = new TabBookmark(candidate, isActive, compact, height, () -> {
            if (candidate == HubTab.MODERATION) {
                HubNotifications.markSeen(candidate);
                ModerationScreen.openFrom(this);
                return;
            }
            if (candidate == HubTab.PROFILE) {
                // The bookmark is always the player's own profile.
                showOwnProfile();
            }
            select(candidate);
        }, EdenParchment.TAB_ACTIVE);
        bookmark.id(HubSpotlights.tab(candidate));
        return bookmark;
    }

    /** Public tab switch, e.g. from a Home attention card. */
    public void selectTab(HubTab tab) {
        select(tab);
    }

    /** Shows a hover card (canvas coordinates), replacing any other. */
    void showHoverCard(net.ledok.vectorlib.client.canvas.CanvasNode card) {
        hoverLayer.clear();
        hoverLayer.add(card);
    }

    /** Hides this hover card (a newer one stays). */
    void hideHoverCard(net.ledok.vectorlib.client.canvas.CanvasNode card) {
        hoverLayer.remove(card);
    }

    /**
     * Buttons at the right end of the page's title row (1.3.105: the Activities browser's «Створити лобі», as in the
     * concept's title bar). Called by a tab as it builds; none restores the plain title.
     */
    void titleActions(net.ledok.vectorlib.client.canvas.CanvasNode... actions) {
        buildPageTitle(HubState.lastTab);
        for (net.ledok.vectorlib.client.canvas.CanvasNode action : actions) {
            pageTitle.item(action);
        }
    }

    /** Shows a player's profile on the Profile tab; null = the player's own. */
    public void openProfile(@org.jetbrains.annotations.Nullable java.util.UUID target) {
        Minecraft mc = Minecraft.getInstance();
        if (target != null && mc.player != null && target.equals(mc.player.getUUID())) {
            target = null;
        }
        HubState.profileTarget = target;
        forgetOtherProfile();
        select(HubTab.PROFILE);
    }

    private static void showOwnProfile() {
        HubState.profileTarget = null;
        forgetOtherProfile();
    }

    /** A page for someone else than who's asked for now isn't shown while the right one loads. */
    private static void forgetOtherProfile() {
        java.util.UUID subject = HubState.profileSubject();
        if (HubState.profileData != null && !HubState.profileData.uuid().equals(subject)) {
            HubState.profileData = null;
        }
    }

    /** Called when a profile page lands (tab open, background change, an admin unlock). */
    public void onProfileData() {
        if (HubState.lastTab == HubTab.PROFILE) {
            refill(() -> ProfileTab.build(this, content));
        }
    }

    /** The open tab again, asking the server for fresh data (a tab picked, or a push the tab can't take in place). */
    private void rebuildContent() {
        refill(this::fillContent);
    }

    private void fillContent() {
        content.clear();
        HubTab tab = HubState.lastTab;
        content.id(HubSpotlights.page(tab));
        buildPageTitle(tab);
        if (!tab.implemented) {
            buildPlaceholder(tab);
        } else if (tab == HubTab.HOME) {
            buildHome();
        } else if (tab == HubTab.PROFILE) {
            java.util.UUID subject = HubState.profileSubject();
            if (subject != null) {
                ClientPlayNetworking.send(new HubPayloads.ProfileRequest(subject));
            }
            ProfileTab.build(this, content);
        } else if (tab == HubTab.PARTY) {
            requestPartyData();
            PartyTab.build(this, content);
        } else if (tab == HubTab.GUILD) {
            ClientPlayNetworking.send(HubPayloads.GuildDataRequest.INSTANCE);
            ClientPlayNetworking.send(HubPayloads.GuildQuestsRequest.INSTANCE);
            if (HubState.guildView == GuildView.BANK) {
                GuildBankView.resubscribe(this);
            }
            GuildTab.build(this, content);
        } else if (tab == HubTab.FRIENDS) {
            // Every visit asks; the server throttles the platform re-fetch.
            ClientPlayNetworking.send(HubPayloads.FriendsDataRequest.INSTANCE);
            FriendsTab.build(this, content);
        } else if (tab == HubTab.MAIL) {
            MailTab.build(this, content);
        } else if (tab == HubTab.DAILIES) {
            ClientPlayNetworking.send(HubPayloads.DailiesDataRequest.INSTANCE);
            DailiesTab.build(this, content);
        } else if (tab == HubTab.KITS) {
            ClientPlayNetworking.send(HubPayloads.KitsRequest.INSTANCE);
            KitsTab.build(this, content);
        } else if (tab == HubTab.REPORTS) {
            ClientPlayNetworking.send(HubPayloads.ReportsRequest.INSTANCE);
            ReportsTab.build(this, content);
        } else if (tab == HubTab.WAYSTONES) {
            HubState.waystoneMessage = null;
            ClientPlayNetworking.send(HubPayloads.WaystonesDataRequest.INSTANCE);
            WaystonesTab.build(this, content);
        } else if (tab == HubTab.ACTIVITIES) {
            ClientPlayNetworking.send(HubPayloads.ActivitiesRequest.INSTANCE);
            if (ActivitiesTab.showingDuels()) {
                // Ranked PvP is a filter of Activities: live duel data while it's shown.
                DuelsTab.entered();
            } else if (ActivitiesTab.showingWagers()) {
                // So is Duels (wager duels): the open page's data, pushed while it's shown.
                WagersTab.entered();
            }
            ActivitiesTab.build(this, content);
        } else if (tab == HubTab.WARDROBE) {
            ClientPlayNetworking.send(HubPayloads.WardrobeRequest.INSTANCE);
            WardrobeTab.build(this, content);
        } else if (tab == HubTab.SETTINGS) {
            ClientPlayNetworking.send(HubPayloads.SettingsDataRequest.INSTANCE);
            SettingsTab.build(this, content);
        }
    }

    private void buildPageTitle(HubTab tab) {
        pageTitle.clear();
        if (HubWindow.compact()) {
            pageTitle.item(titleLine());
            pageTitle.item(EdenParchment.text(tab.displayName(), EdenParchment.INK_MID));
            pageTitle.item(titleLine());
        } else {
            pageTitle.item(EdenParchment.text(tab.displayName(), EdenParchment.INK).scale(1.2f));
            pageTitle.spacer();
        }
    }

    private static Flex titleLine() {
        Flex line = Flex.column();
        line.sizing(Sizing.expand(), Sizing.fixed(1));
        line.backgroundFill(EdenParchment.HAIRLINE);
        return line;
    }

    private void buildPlaceholder(HubTab tab) {
        Flex center = Flex.column().gap(4).justify(Justify.CENTER).alignItems(Align.CENTER);
        center.sizing(Sizing.fill(), Sizing.expand());
        center.item(EdenParchment.text(tab.label(), EdenParchment.INK_MID));
        center.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.wip"), EdenParchment.INK_DIM));
        content.item(center);
    }

    // ------------------------------------------------------------------ Home

    private void buildHome() {
        HubPayloads.HomeData data = HubState.homeData;
        if (data == null) {
            Flex center = Flex.column().justify(Justify.CENTER).alignItems(Align.CENTER);
            center.sizing(Sizing.fill(), Sizing.expand());
            center.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.home.loading"),
                    EdenParchment.INK_DIM));
            content.item(center);
            return;
        }

        Flex card = playerStrip(data);
        card.id(HubSpotlights.HOME_CARD);
        content.item(card);
        boolean compact = HubWindow.compact();
        if (compact) {
            content.item(EdenParchment.spacer(2));
        }
        Flex actions = attention(data);
        actions.id(HubSpotlights.HOME_ACTIONS);
        content.item(actions);
        if (compact) {
            content.item(EdenParchment.spacer(2));
        }
        Flex news = news(data);
        news.id(HubSpotlights.HOME_NEWS);
        content.item(news);
    }

    /**
     * The player's card: the Minestar level ring on the left, head, name and group, then balance,
     * dailies and playtime — over the player's profile background (like their profile page).
     */
    private Flex playerStrip(HubPayloads.HomeData data) {
        boolean compact = HubWindow.compact();
        Minecraft mc = Minecraft.getInstance();
        // Light text over a picked background; the theme's card look without one.
        boolean pictured = net.ledok.eden_ld.client.profile.ProfileBackgrounds.shown(data.background());
        var palette = net.ledok.eden_ld.client.profile.ProfileBackgrounds.palette(data.background());
        int text = pictured ? palette.text() : EdenParchment.INK;
        int dim = pictured ? palette.textDim() : compact ? EdenParchment.INK_DIM : EdenParchment.INK_MID;
        boolean shadow = pictured ? palette.shadow() : EdenParchment.TEXT_SHADOW;
        Insets padding = compact ? Insets.of(5, 8, 5, 8) : Insets.of(7, 10, 7, 10);
        Flex strip = Flex.row().gap(8).padding(padding).alignItems(Align.CENTER);
        strip.sizing(Sizing.fill(), Sizing.content());
        strip.background(pictured ? ProfileTab.picture(data.background(), ProfileTab.Surface.HOME)
                : EdenParchment.framed(EdenParchment.ROW_BG, EdenParchment.HAIRLINE));

        if (data.hasLevel()) {
            float progress = data.levelXpNeeded() > 0 ? (float) data.levelXp() / data.levelXpNeeded() : 0f;
            LevelRing ring = new LevelRing(28, 3, data.level(), progress, text,
                    pictured ? (text & 0xFFFFFF) | 0x50000000 : EdenParchment.BAR_TRACK, false);
            // Local mode: Eden's own level, no XP and no Minestar name (review finding 87).
            ring.tooltip(data.local() ? Component.translatable("gui.eden_ld.hub.home.level_local", data.level())
                    : Component.translatable("gui.eden_ld.hub.home.level", data.level(), data.levelXp(),
                    data.levelXpNeeded()));
            strip.item(ring);
        }
        if (mc.player != null) {
            ResourceLocation skin = mc.player.getSkin().texture();
            CanvasGroup face = new CanvasGroup();
            int size = compact ? 22 : 26;
            face.add(ImageNode.of(skin, 0, 0, size, size, 64, 64).region(8, 8, 8, 8));
            face.add(ImageNode.of(skin, 0, 0, size, size, 64, 64).region(40, 8, 8, 8));
            strip.item(face);
        }

        Flex names = Flex.column().gap(2);
        String playerName = mc.player != null ? mc.player.getGameProfile().getName() : "";
        Component decorated = mc.player != null ? PlayerNames.of(mc.player.getUUID(), playerName)
                : Component.literal(playerName);
        // No separate prime badge: the role icon (or LuckPerms prefix) already says it.
        TextNode nameNode = TextNode.of(decorated).color(text).shadow(shadow).scale(compact ? 1 : 1.18f).ellipsis(true);
        names.item(nameNode);
        if (mc.player != null) {
            java.util.UUID self = mc.player.getUUID();
            nameShown(self, nameNode, () -> nameNode.text(PlayerNames.of(self, playerName)));
        }
        if (!data.group().isEmpty()) {
            names.item(TextNode.of(Component.translatable("gui.eden_ld.hub.home.group", data.group()))
                    .color(dim).shadow(shadow).ellipsis(true));
        }
        strip.item(names);
        strip.spacer();

        Flex stats = Flex.column().gap(2).alignItems(Align.END);
        if (data.hasEconomy()) {
            stats.item(net.ledok.vectorlib.client.canvas.TextNode.of(
                    Component.translatable("gui.eden_ld.hub.home.balance", data.balance())).color(text).shadow(shadow)
                    .id(HubSpotlights.BALANCE));
        }
        int[] dailies = HubState.dailiesProgress();
        if (dailies[1] > 0) {
            stats.item(net.ledok.vectorlib.client.canvas.TextNode.of(
                    Component.translatable("gui.eden_ld.hub.home.dailies", dailies[0], dailies[1]))
                    .color(dailies[0] == dailies[1] ? (pictured ? palette.good() : EdenParchment.GOOD) : dim).shadow(shadow));
        }
        if (!stats.children().isEmpty()) {
            strip.item(stats);
        }
        int nameWidth = (int) (innerWidth - 64 - (data.hasLevel() ? 36 : 0) - stats.measure(-1, -1)[0]);
        for (CanvasNode node : names.children()) {
            if (node instanceof TextNode label) {
                label.maxWidth(Math.max(40, nameWidth));
            }
        }
        names.tooltip(() -> List.of(nameNode.text()));
        return strip;
    }

    private record HomeAction(Component description, Component verb, Runnable run) {
    }

    private Flex attention(HubPayloads.HomeData data) {
        boolean compact = HubWindow.compact();
        Flex box = Flex.column().gap(4);
        box.sizing(Sizing.fill(), Sizing.content());
        List<HomeAction> actions = new ArrayList<>();
        int partyInvites = HubState.partyData != null ? HubState.partyData.myInvites().size() : data.partyInvites();
        int friendRequests = HubState.friendsAvailable() ? HubState.friendRequestCount() : 0;
        int unreadMail = HubState.mailData == null ? 0
                : (int) HubState.mailData.mails().stream().filter(mail -> !mail.read()).count();
        int guildInvites = HubState.guildInvites();
        int dailiesClaimable = HubState.dailiesClaimable();
        if (compact) {
            addAttention(actions, "guild_invites", guildInvites, HubTab.GUILD);
        }
        addAttention(actions, "unread_mail", unreadMail, HubTab.MAIL);
        if (!compact) {
            addAttention(actions, "unread_reports", HubNotifications.count(HubTab.REPORTS), HubTab.REPORTS);
            addAttention(actions, "party_invites", partyInvites, HubTab.PARTY);
            addAttention(actions, "guild_invites", guildInvites, HubTab.GUILD);
            addAttention(actions, "friend_requests", friendRequests, HubTab.FRIENDS);
            addAttention(actions, "dailies_claimable", dailiesClaimable, HubTab.DAILIES);
        }

        List<Component> unlocks = HubNotifications.enabled(HubNotifications.Kind.ACTIVITIES) ? HubState.activityUnlocks : List.of();
        if (!unlocks.isEmpty()) {
            actions.add(new HomeAction(ActivitiesTab.homeLine(unlocks), attentionVerb(HubTab.ACTIVITIES),
                    () -> selectTab(HubTab.ACTIVITIES)));
        }
        HubPayloads.DuelsStatus duels = HubNotifications.enabled(HubNotifications.Kind.DUELS) ? HubState.duelsStatus : null;
        if (duels != null && duels.searching()) {
            actions.add(compact ? actions.size() : 0, duelAction(duels));
        }
        if (compact) {
            addAttention(actions, "dailies_claimable", dailiesClaimable, HubTab.DAILIES);
            addAttention(actions, "friend_requests", friendRequests, HubTab.FRIENDS);
            addAttention(actions, "party_invites", partyInvites, HubTab.PARTY);
        }
        // Other mods' events that want the player now (1.3.163): a tournament's registration, their match soon.
        for (HubPayloads.EventLine event : EventCards.events()) {
            if (event.home().isEmpty()) {
                continue;
            }
            Runnable run = event.homeAction().isEmpty() ? () -> selectTab(HubTab.ACTIVITIES)
                    : () -> EventCards.press(event, event.homeAction());
            actions.add(0, new HomeAction(event.home().get(), EventCards.homeVerb(event), run));
        }
        if (data.shopPending() > 0) {
            actions.add(new HomeAction(Component.translatable("gui.eden_ld.hub.home.shop_pending", data.shopPending()),
                    Component.translatable("gui.eden_ld.hub.home.claim"), () -> {
                        Minecraft mc = Minecraft.getInstance();
                        if (mc.player != null) {
                            mc.player.connection.sendCommand("shop-receive");
                        }
                        requestHomeData();
                    }));
        }
        if (actions.isEmpty()) {
            box.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.home.caught_up"),
                    compact ? EdenParchment.INK_DIM : EdenParchment.INK_MID));
            return box;
        }
        if (compact) {
            for (HomeAction action : actions) {
                box.item(compactAttentionRow(action));
            }
            return box;
        }

        box.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.home.attention"), EdenParchment.INK));
        int columns = Math.min(actions.size(), innerWidth >= 660 ? 3 : 2);
        int rows = (actions.size() + columns - 1) / columns;
        float gap = 5;
        float lane = rows > 2 ? 6 : 0;
        float cellWidth = (innerWidth - lane - (columns - 1) * gap) / columns;
        float cellHeight = 21;
        Grid grid = Grid.of(columns).gap(gap, gap).cell(cellWidth, cellHeight);
        for (HomeAction action : actions) {
            Button button = EdenParchment.button(action.description(), cellWidth, cellHeight, action.run());
            button.secondary(action.verb()).cutSecondaryFirst(true);
            button.tooltip(action.description(), action.verb());
            grid.item(button);
        }
        if (rows > 2) {
            float height = 2 * cellHeight + gap;
            ScrollPanel scroll = HubScroll.panel("home/attention", innerWidth, height, grid);
            scroll.sizing(Sizing.fill(), Sizing.fixed(height));
            box.item(scroll);
        } else {
            box.item(grid);
        }
        return box;
    }

    private void addAttention(List<HomeAction> actions, String key, int count, HubTab tab) {
        if (count > 0 && available(tab)) {
            actions.add(new HomeAction(Component.translatable("gui.eden_ld.hub.home." + key, count), attentionVerb(tab),
                    () -> selectTab(tab)));
        }
    }

    private static Component attentionVerb(HubTab tab) {
        return HubWindow.compact() ? Component.translatable("gui.eden_ld.hub.home.view") : tab.displayName();
    }

    private static Flex compactAttentionRow(HomeAction action) {
        Flex row = Flex.row().gap(8).padding(Insets.of(4, 6, 4, 6)).alignItems(Align.CENTER);
        row.sizing(Sizing.fill(), Sizing.content());
        row.background(EdenParchment.framed(EdenParchment.ROW_BG_ALT, EdenParchment.HAIRLINE));
        float textInset = MIN_WIDTH - PAGE_PADDING.horizontal() - 260;
        row.item(Label.of(innerWidth - textInset, action.description()).color(EdenParchment.INK));
        row.spacer();
        row.item(EdenParchment.fitButton(action.verb(), 60, 14, action.run()));
        return row;
    }

    private HomeAction duelAction(HubPayloads.DuelsStatus status) {
        Component mode = Component.translatable("gui.eden_ld.hub.duels.mode."
                + (status.oneVsOne() && status.twoVsTwo() ? "both" : status.twoVsTwo() ? "2v2" : "1v1"));
        Component text;
        if (status.pending()) {
            text = Component.translatable("gui.eden_ld.hub.home.duel_pending");
        } else {
            long seconds = Math.max(0, (status.searchingMillis() + System.currentTimeMillis() - HubState.duelsStatusAt) / 1000);
            text = Component.translatable("gui.eden_ld.hub.home.duel_searching", mode,
                    String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60));
        }
        return new HomeAction(text, Component.translatable("gui.eden_ld.hub.duels.leave"),
                () -> ClientPlayNetworking.send(new HubPayloads.DuelsQueue(-1, false)));
    }

    /** Fresh Wardrobe data (tab opened, something worn, bought or given), or a filter change. */
    public void onWardrobeData() {
        if (HubState.lastTab == HubTab.WARDROBE) {
            refill(() -> WardrobeTab.build(this, content));
        }
    }

    /** The duel queue changed (joined, left, matched): the Home card follows. */
    public void onDuelsStatus() {
        if (HubState.lastTab == HubTab.HOME) {
            rebuildContent();
        }
    }

    private Flex news(HubPayloads.HomeData data) {
        return news(data.news(), (int) innerWidth - NEWS_INSET, "home/news");
    }

    /**
     * A tab with nothing to show yet: its icon, a short title and one helpful line, centered —
     * instead of a lone dim sentence in a big empty panel.
     */
    static Flex emptyState(HubTab tab, Component title, Component line) {
        Flex center = Flex.column().gap(5).justify(Justify.CENTER).alignItems(Align.CENTER);
        center.sizing(Sizing.fill(), Sizing.expand());
        HubIcons.Icon icon = HubIcons.tab(tab);
        if (icon != null) {
            Flex art = Flex.column();
            art.sizing(Sizing.fixed(32), Sizing.fixed(32));
            art.item(icon.node(32));
            center.item(art);
        }
        center.item(EdenParchment.text(title, EdenParchment.INK_MID));
        center.item(EdenParchment.text(line, EdenParchment.INK_DIM, 260));
        return center;
    }

    /** The news panel's text width at the smallest hub (the Moderation preview's width). */
    static final int NEWS_WIDTH = 380;
    /** How much narrower the news text is than the tab: the box's padding and scroll lane. */
    private static final int NEWS_INSET = (int) (MIN_WIDTH - PAGE_PADDING.horizontal()) - NEWS_WIDTH;

    /**
     * The Home tab's news panel: the Markdown in the reader's language (else the default), scrolling
     * when long. The Moderation window's News preview draws the same panel.
     */
    static Flex news(HubPayloads.NewsView news, int textWidth, String scrollKey) {
        String text = news.text(HubLanguage.code());
        Flex box = Flex.column().gap(3).padding(Insets.of(6, 8, 6, 8));
        // No news: just the heading and one line, not a tall empty box.
        box.sizing(Sizing.fill(), text.isBlank() ? Sizing.content() : Sizing.expand());
        box.background(EdenParchment.framed(EdenParchment.ROW_BG, EdenParchment.HAIRLINE));
        box.item(EdenParchment.text(
                Component.translatable("gui.eden_ld.hub.home.news"), EdenParchment.INK_MID));
        box.item(EdenParchment.hairline());
        Component body = text.isBlank()
                ? Component.translatable("gui.eden_ld.hub.home.no_news")
                : net.ledok.vectorlib.text.MarkdownText.parse(text);
        Flex lines = Flex.column();
        // No theme shadow: it doubles colored and dark Markdown text.
        lines.item(EdenParchment.text(body, text.isBlank() ? EdenParchment.INK_DIM : EdenParchment.INK, textWidth).shadow(false));
        if (text.isBlank()) {
            box.item(lines);
            return box;
        }
        net.ledok.vectorlib.client.canvas.widget.ScrollPanel scroll = HubScroll.panel(scrollKey, textWidth + 6, 60, lines);
        scroll.sizing(Sizing.fill(), Sizing.expand());
        box.item(scroll);
        return box;
    }

    /** Called by the client payload receiver when fresh Home data lands. */
    public void onHomeData() {
        // Home data carries Friends availability and the request count badge.
        rebuildNavigation();
        if (HubState.lastTab == HubTab.HOME) {
            rebuildContent();
        } else if (HubState.lastTab == HubTab.WARDROBE && !HubWindow.compact()) {
            onWardrobeData();
        }
    }

    /**
     * The balance changed (guild bank, a purchase, coins): Home and the Wardrobe preview show it live.
     * Mail gets its own resend from the coin moves that start on it.
     */
    public void onBalance() {
        if (HubState.lastTab == HubTab.HOME) {
            rebuildContent();
        } else if (HubState.lastTab == HubTab.WARDROBE && !HubWindow.compact()) {
            onWardrobeData();
        }
    }

    /** Fresh «Звернення» data, or the form changed (kind, player): the tab again. */
    public void onReportsData() {
        // The tab's badge counts unread staff replies.
        rebuildNavigation();
        if (HubState.lastTab == HubTab.REPORTS) {
            refill(() -> {
                content.id(HubSpotlights.page(HubTab.REPORTS));
                ReportsTab.build(this, content);
            });
        } else if (HubState.lastTab == HubTab.HOME) {
            rebuildContent();
        }
    }

    /** Fresh kits (joined, the tab opened, a claim): the tab bar (the tab itself, its badge) and the tab. */
    public void onKitsData() {
        rebuildNavigation();
        if (HubState.lastTab == HubTab.KITS) {
            relayoutKits();
        }
    }

    /** The Kits tab again from the data it has (a cooldown ran out: its card turns claimable). */
    void relayoutKits() {
        refill(() -> {
            content.id(HubSpotlights.page(HubTab.KITS));
            KitsTab.build(this, content);
        });
    }

    /** Fresh guild level and quest data refreshes the views that show it. */
    public void onGuildQuests() {
        if (HubState.lastTab == HubTab.GUILD
                && (HubState.guildView == GuildView.OVERVIEW
                    || HubState.guildView == GuildView.QUESTS || HubState.guildView == GuildView.LEVEL)) {
            refill(() -> GuildTab.build(this, content));
        }
    }

    /** Called when fresh guild data or a guild chat line lands. */
    public void onGuildData() {
        if (HubState.lastTab == HubTab.GUILD) {
            refill(() -> GuildTab.build(this, content));
            // Joining or leaving a guild, or another sub-tab: the help window's ▶ follows.
            HubHelp.refreshTour();
        } else if (HubState.lastTab == HubTab.HOME) {
            rebuildContent();
        }
    }

    /** Called when fresh daily quest data lands (tab open, progress, claims, rerolls). */
    /** The mailbox changed (new mail, a claim, a read): the tab bar (badge, a first-time Mail tab) and the tab. */
    public void onMailData() {
        rebuildNavigation();
        if (HubState.lastTab == HubTab.MAIL) {
            refill(() -> MailTab.build(this, content));
        } else if (HubState.lastTab == HubTab.HOME) {
            rebuildContent();
        }
    }

    public void onDailiesData() {
        if (HubState.lastTab == HubTab.DAILIES) {
            refill(() -> DailiesTab.build(this, content));
        } else if (HubState.lastTab == HubTab.HOME) {
            rebuildContent();
        }
    }

    /** Called when waystone data or a refused teleport lands. */
    public void onWaystonesData() {
        if (HubState.lastTab == HubTab.WAYSTONES) {
            refill(() -> WaystonesTab.build(this, content));
        }
    }

    /** Other mods' events changed (1.3.163): Home's cards and the Activities tab's event cards follow. */
    public void onEventsData() {
        if (HubState.lastTab == HubTab.HOME && HubState.homeData != null) {
            rebuildContent();
        } else if (HubState.lastTab == HubTab.ACTIVITIES) {
            onActivitiesData();
        }
    }

    /** Fresh Activities data (tab opened), or a filter/sort change. */
    public void onActivitiesData() {
        if (HubState.lastTab == HubTab.ACTIVITIES) {
            refill(() -> ActivitiesTab.build(this, content));
            // Duels picked or left: the help window's ▶ follows.
            HubHelp.refreshTour();
        }
    }

    /** Fresh Ranked PvP data (its filter opened, a queue or match change), or a view switch. */
    public void onDuelsData() {
        if (HubState.lastTab == HubTab.ACTIVITIES && ActivitiesTab.showingDuels()) {
            refill(() -> ActivitiesTab.build(this, content));
        }
    }

    /**
     * Fresh wager data (a page opened, a push, an action's answer). {@code availability}: wager duels were switched
     * on or off, so the Activities filters change too.
     */
    public void onWagerData(boolean availability) {
        if (HubState.lastTab == HubTab.ACTIVITIES && (availability || ActivitiesTab.showingWagers())) {
            refill(() -> ActivitiesTab.build(this, content));
        }
    }

    /** New unlocks seen or arrived: the tab badge, and the Home card. */
    public void onActivityUnlocks() {
        rebuildNavigation();
        if (HubState.lastTab == HubTab.HOME) {
            rebuildContent();
        }
    }

    /** A new hub theme was applied: reskin the canvas and rebuild everything visible. */
    /** The hub language changed (Settings → Visual): everything is drawn again in it. */
    public void onLanguageChanged() {
        HubLanguage.apply();
        onThemeChanged();
    }

    public void onThemeChanged() {
        canvas().theme(EdenParchment.THEME);
        updatePanelStyle();
        decorate();
        rebuildNavigation();
        buildPageTitle(HubState.lastTab);
        relayout();
    }

    private void updatePanelStyle() {
        boolean compact = HubWindow.compact();
        root.background(compact ? null : EdenParchment.panel());
        page.background(compact ? EdenParchment.panel() : null);
    }

    // ------------------------------------------------------------------ theme decorations

    /** Places the active theme's decorations around the panel. */
    private void decorate() {
        decorationsBehind.clear();
        decorationsFront.clear();
        net.ledok.eden_ld.client.theme.HubTheme theme = net.ledok.eden_ld.client.theme.HubThemes
                .get(net.ledok.eden_ld.client.theme.HubThemes.selected());
        if (theme == null) {
            return;
        }
        for (net.ledok.eden_ld.client.theme.HubTheme.Decoration decoration : theme.decorations()) {
            float[] at = decorationPosition(decoration);
            net.ledok.eden_ld.client.theme.HubTheme.Image image = decoration.image();
            net.ledok.vectorlib.client.canvas.ImageNode node = net.ledok.vectorlib.client.canvas.ImageNode.of(
                    image.texture(), at[0], at[1], decoration.width(), decoration.height(), image.width(), image.height());
            node.pickable(false);
            (decoration.front() ? decorationsFront : decorationsBehind).add(node);
        }
    }

    /** Top-left corner of a decoration: its anchor point on the panel's same point, plus its offset. */
    private float[] decorationPosition(net.ledok.eden_ld.client.theme.HubTheme.Decoration decoration) {
        String anchor = decoration.anchor();
        float fx = anchor.endsWith("left") ? 0 : anchor.endsWith("right") ? 1 : 0.5f;
        float fy = anchor.startsWith("top") ? 0 : anchor.startsWith("bottom") ? 1 : 0.5f;
        float x = canvas().width() * fx - decoration.width() * fx + decoration.x();
        float top = HubWindow.compact() ? COMPACT_ACTIVE_HEIGHT : 0;
        float y = top + (canvas().height() - top) * fy - decoration.height() * fy + decoration.y();
        return new float[]{x, y};
    }

    /**
     * Names restyled (LuckPerms prefixes, roles, titles, or someone joined/left — {@code changed}: whose look changed):
     * only those names on the open page are drawn again, in place. The page itself isn't rebuilt (report #40: it was,
     * on every join and leave, and the field being typed in lost its focus); a page without them is left alone.
     */
    public void onNameStyles(java.util.Set<java.util.UUID> changed) {
        for (java.util.UUID uuid : changed) {
            java.util.List<ShownName> shown = shownNames.get(uuid);
            if (shown == null) {
                continue;
            }
            // Names a list filtered away since (a search typed) are dropped here.
            shown.removeIf(name -> name.node().canvas() == null);
            java.util.List.copyOf(shown).forEach(name -> name.redraw().run());
        }
    }

    /** The title definitions changed (join, /reload): the pages that show titles are drawn again. */
    public void onTitleDefinitions() {
        if (HubState.lastTab == HubTab.PROFILE || HubState.lastTab == HubTab.WARDROBE
                || HubState.lastTab == HubTab.FRIENDS) {
            relayout();
        }
    }

    /**
     * Styled names on the open page, by player: each draws its name again when that player's look changes
     * ({@link #onNameStyles}). Emptied with the page ({@link #refill}).
     */
    private final java.util.Map<java.util.UUID, java.util.List<ShownName>> shownNames = new java.util.HashMap<>();

    private record ShownName(net.ledok.vectorlib.client.canvas.CanvasNode node, Runnable redraw) {
    }

    /** A styled name on the open page, in {@code node}: {@code redraw} draws it again when {@code uuid}'s look changes. */
    void nameShown(java.util.UUID uuid, net.ledok.vectorlib.client.canvas.CanvasNode node, Runnable redraw) {
        if (uuid == null) {
            return;
        }
        java.util.List<ShownName> shown = shownNames.computeIfAbsent(uuid, key -> new java.util.ArrayList<>());
        if (!filling) {
            // A list refilled in place (a search typed, FriendsTab.fillPlayers): its old rows are detached by now, so
            // their entries go — the list stays as long as what's on screen, not one entry per keystroke. Not while
            // the page builds: its nodes are only attached once it's done (refill empties the registry anyway).
            shown.removeIf(name -> name.node().canvas() == null);
        }
        shown.add(new ShownName(node, redraw));
    }

    /** {@link #refill} is building the page: names registered now aren't attached yet. */
    private boolean filling;

    /**
     * Adds a node showing {@code uuid}'s styled name to {@code parent}; {@code make} draws it again in the same place
     * when their look changes (a chat line: role icon, prefix, name color).
     */
    void liveName(Flex parent, java.util.UUID uuid, java.util.function.Supplier<net.ledok.vectorlib.client.canvas.CanvasNode> make) {
        net.ledok.vectorlib.client.canvas.CanvasNode[] shown = {parent.item(make.get())};
        nameShown(uuid, parent, () -> {
            int at = parent.children().indexOf(shown[0]);
            if (at >= 0) {
                parent.remove(shown[0]);
                shown[0] = parent.add(at, make.get());
            }
        });
    }

    /** Called when fresh settings land (tab open, or the server's echo of a change). */
    public void onSettingsData() {
        if (HubState.lastTab == HubTab.SETTINGS) {
            refill(() -> SettingsTab.build(this, content));
        }
    }

    /** Called when fresh friends data lands (tab open, friend actions, players joining/leaving). */
    public void onFriendsData() {
        rebuildNavigation();
        if (HubState.lastTab == HubTab.FRIENDS) {
            refill(() -> FriendsTab.build(this, content));
        } else if (HubState.lastTab == HubTab.HOME) {
            rebuildContent();
        }
    }

    /** Called when the ignore list changes: badges, list order, chat panels and Settings → Privacy follow. */
    public void onIgnoreData() {
        rebuildNavigation();
        rebuildContent();
    }

    /** Called when fresh party data (or a chat line) lands. */
    public void onPartyData() {
        if (HubState.lastTab == HubTab.PARTY) {
            refill(() -> PartyTab.build(this, content));
        } else if (HubState.lastTab == HubTab.FRIENDS) {
            // Party-invite buttons on friend rows follow the party candidate list.
            refill(() -> FriendsTab.build(this, content));
        } else if (HubState.lastTab == HubTab.HOME) {
            // The Home attention cards show the party invite count — keep it live.
            rebuildContent();
        }
    }

    private void requestHomeData() {
        ClientPlayNetworking.send(HubPayloads.HomeDataRequest.INSTANCE);
    }

    private boolean partyDataRequested;

    private void requestPartyData() {
        if (!partyDataRequested) {
            partyDataRequested = true;
            ClientPlayNetworking.send(HubPayloads.PartyDataRequest.INSTANCE);
        }
    }
}
