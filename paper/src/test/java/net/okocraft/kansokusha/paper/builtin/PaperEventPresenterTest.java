package net.okocraft.kansokusha.paper.builtin;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.translation.GlobalTranslator;
import net.minecraft.nbt.CompoundTag;
import net.okocraft.kansokusha.api.actor.PlayerActor;
import net.okocraft.kansokusha.api.event.EventPayload;
import net.okocraft.kansokusha.api.event.PayloadGeneration;
import net.okocraft.kansokusha.api.position.BlockPosition;
import net.okocraft.kansokusha.common.command.EventRenderer;
import net.okocraft.kansokusha.common.language.LanguageProvider;
import net.okocraft.kansokusha.common.search.SearchPage;
import net.okocraft.kansokusha.common.search.StoredPayload;
import net.okocraft.kansokusha.paper.command.KansokushaCommands;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

class PaperEventPresenterTest {

    private static final Instant NOW = Instant.parse("2026-10-25T00:00:00Z");
    private final EventRenderer renderer = PaperEventPresenter.renderer(Clock.fixed(NOW, ZoneOffset.UTC), ZoneOffset.UTC);

    private org.mockito.MockedStatic<org.bukkit.Bukkit> itemFactory;

    @org.junit.jupiter.api.BeforeEach
    void installItemFactory() {
        this.itemFactory = PaperItemViewTestSupport.install();
    }

    @AfterEach
    void cleanup() {
        LanguageProvider.unload();
        this.itemFactory.close();
    }

    @Test
    void testNamesUseRegistryKeysAndSafeFallbacks() {
        var stone = PaperEventNames.name(Key.key("minecraft:stone"), EventRenderer.NameKind.BLOCK);
        Assertions.assertEquals("block.minecraft.stone", ((TranslatableComponent) stone).key());
        var diamond = PaperEventNames.name(Key.key("minecraft:diamond"), EventRenderer.NameKind.ITEM);
        Assertions.assertEquals("item.minecraft.diamond", ((TranslatableComponent) diamond).key());
        var creeper = PaperEventNames.name(Key.key("minecraft:creeper"), EventRenderer.NameKind.ENTITY);
        Assertions.assertEquals("entity.minecraft.creeper", ((TranslatableComponent) creeper).key());
        Assertions.assertEquals(Component.text("custom:stone"),
            PaperEventNames.name(Key.key("custom:stone"), EventRenderer.NameKind.BLOCK));
        Assertions.assertEquals(Component.text("minecraft:missing_block"),
            PaperEventNames.name(Key.key("minecraft:missing_block"), EventRenderer.NameKind.BLOCK));
    }

    @Test
    void testBreakDoesNotClaimSuccessAndInspectionOmitsLocation(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        var event = event("block_break", new CompoundTag());
        var search = this.renderer.row(event, true, true);
        var inspection = this.renderer.row(event, true, false);
        var english = plain(search, Locale.ENGLISH);
        Assertions.assertTrue(english.contains("Alice break"), english);
        Assertions.assertTrue(english.contains("(1,64,2)"), english);
        Assertions.assertFalse(plain(inspection, Locale.ENGLISH).contains("(1,64,2)"));
        Assertions.assertEquals(ClickEvent.runCommand("/kansokusha event " + event.eventId()), search.clickEvent());
        Assertions.assertNull(this.renderer.row(event, false, true).clickEvent());
        Assertions.assertTrue(plain(inspection, Locale.JAPANESE).contains("Alice 破壊"));
    }

    @Test
    void testBeforeAfterAndFullDetails(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        var payload = new CompoundTag();
        var before = new CompoundTag();
        before.putString("Name", "minecraft:stone");
        var after = new CompoundTag();
        after.putString("Name", "minecraft:air");
        payload.put("pre_state", before);
        payload.put("post_state", after);
        payload.putString("source_event", "block_fade");
        var content = new PaperEventPresenter().present(event("natural_block_change", payload), true, this.renderer).orElseThrow();
        var details = content.details().stream().map(line -> plain(line, Locale.ENGLISH)).toList();
        Assertions.assertTrue(details.stream().anyMatch(line -> line.contains("Before") && line.contains("Stone")), details.toString());
        Assertions.assertTrue(details.stream().anyMatch(line -> line.contains("After") && line.contains("Air")), details.toString());
        Assertions.assertFalse(plain(content.summary(), Locale.ENGLISH).contains("block_fade"));
        Assertions.assertTrue(plain(content.hover(), Locale.ENGLISH).contains("block_fade"));
    }

    @Test
    void testForeignUnknownGenerationAndMalformedPayloadDoNotDecode() {
        var valid = event("block_break", new CompoundTag());
        var presenter = new PaperEventPresenter();
        for (var type : new String[]{"custom:block_break", "kansokusha:unknown"}) {
            var event = new SearchPage.Event(valid.eventId(), Key.key(type), NOW, valid.server(), valid.world(),
                valid.position(), valid.actor(), valid.actorName(), valid.targetType(), valid.searchText(), valid.payload());
            Assertions.assertTrue(presenter.present(event, true, this.renderer).isEmpty());
        }
        for (var payload : new StoredPayload[]{
            new StoredPayload(new PayloadGeneration(2), EventPayload.copyOf(new byte[]{-1})),
            new StoredPayload(PayloadGeneration.FIRST, EventPayload.copyOf(new byte[]{-1}))}) {
            var event = new SearchPage.Event(valid.eventId(), valid.eventType(), NOW, valid.server(), valid.world(),
                valid.position(), valid.actor(), valid.actorName(), valid.targetType(), valid.searchText(), Optional.of(payload));
            Assertions.assertTrue(presenter.present(event, true, this.renderer).isEmpty());
        }
    }

    @Test
    void testCommunicationPreviewAndFullOriginalText(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        var payload = new CompoundTag();
        var command = "<red>/say " + "a".repeat(200) + " END";
        payload.putString("command", command);
        var content = new PaperEventPresenter().present(event("paper_player_command", payload), true, this.renderer).orElseThrow();
        Assertions.assertTrue(plain(content.summary(), Locale.ENGLISH).contains("command"));
        Assertions.assertFalse(plain(content.summary(), Locale.ENGLISH).contains(" END"));
        Assertions.assertEquals(command, content.sections().get("text_command").lines().get().stream()
            .map(line -> plain(line, Locale.ENGLISH)).collect(java.util.stream.Collectors.joining()));
        payload = new CompoundTag();
        payload.putString("from_world", "minecraft:the_nether");
        content = new PaperEventPresenter().present(event("player_world_change", payload), true, this.renderer).orElseThrow();
        var summary = content.details().stream().map(line -> plain(line, Locale.ENGLISH)).collect(java.util.stream.Collectors.joining());
        Assertions.assertTrue(summary.contains("minecraft:the_nether"), summary);
        Assertions.assertTrue(summary.contains("minecraft:overworld"), summary);
    }

    @Test
    void testLargePayloadStillHasAUsefulSentence(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        var original = event("block_break", new CompoundTag());
        var event = new SearchPage.Event(original.eventId(), original.eventType(), original.occurredAt(),
            original.server(), original.world(), original.position(), original.actor(), original.actorName(),
            original.targetType(), original.searchText());
        var text = plain(this.renderer.row(event, true, false), Locale.ENGLISH);
        Assertions.assertTrue(text.contains("Alice break"), text);
        Assertions.assertFalse(text.contains("payload omitted"), text);
    }

    @Test
    void testCurrentMinecraftBlockStateNeverLeaksIntoRows(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        var payload = new CompoundTag();
        payload.put("pre_state", net.minecraft.nbt.NbtUtils.writeBlockState(net.minecraft.world.level.block.Blocks.AIR.defaultBlockState()));
        payload.put("post_state", net.minecraft.nbt.NbtUtils.writeBlockState(net.minecraft.world.level.block.Blocks.SMALL_AMETHYST_BUD.defaultBlockState()));
        payload.putString("source_event", "block_spread");
        var content = new PaperEventPresenter().present(event("natural_block_change", payload), true, this.renderer).orElseThrow();
        var row = plain(content.summary(), Locale.JAPANESE);
        Assertions.assertFalse(row.contains("properties"), row);
        Assertions.assertFalse(row.contains("block_spread"), row);
        Assertions.assertFalse(row.contains("変更前"), row);
        var overview = content.details().stream().map(line -> plain(line, Locale.ENGLISH)).collect(java.util.stream.Collectors.joining());
        Assertions.assertFalse(overview.contains("{id:"), overview);
        Assertions.assertFalse(overview.contains("facing"), overview);
        Assertions.assertTrue(overview.contains("Small Amethyst Bud"), overview);
        Assertions.assertTrue(content.sections().containsKey("raw"));
    }

    @Test
    void testShortRowsAndStateOnlyOnHover(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        var before = net.minecraft.nbt.NbtUtils.writeBlockState(net.minecraft.world.level.block.Blocks.SMALL_AMETHYST_BUD.defaultBlockState());
        var after = before.copy();
        after.getCompoundOrEmpty("properties").putString("facing", "down");
        var payload = new CompoundTag();
        payload.put("pre_state", before);
        payload.put("post_state", after);
        payload.putString("source_event", "block_grow");
        var event = event("natural_block_change", payload);
        var row = this.renderer.row(event, true, true);
        var visible = plain(row, Locale.JAPANESE);
        Assertions.assertFalse(visible.contains("\n"), visible);
        Assertions.assertFalse(visible.contains("facing"), visible);
        Assertions.assertFalse(visible.contains("block_grow"), visible);
        Assertions.assertTrue(GlobalTranslator.render(row, Locale.ENGLISH).toString().contains("facing"));
        Assertions.assertTrue(visible.codePointCount(0, visible.length()) < 100, visible);
        var mode = new CompoundTag();
        mode.putString("old_gamemode", "survival");
        mode.putString("new_gamemode", "creative");
        var content = new PaperEventPresenter().present(event("player_gamemode_change", mode), true, this.renderer).orElseThrow();
        Assertions.assertEquals(java.util.Set.of("raw"), content.sections().keySet());
        System.out.println("Compact JA row: " + visible);
    }

    @Test
    void testBreakPropertiesRemainAccessibleOnTargetHover(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        var state = net.minecraft.nbt.NbtUtils.writeBlockState(net.minecraft.world.level.block.Blocks.OAK_LOG.defaultBlockState());
        var original = event("block_break", state.getCompoundOrEmpty("properties"));
        var event = new SearchPage.Event(original.eventId(), original.eventType(), original.occurredAt(), original.server(),
            original.world(), original.position(), original.actor(), original.actorName(), Optional.of(Key.key("minecraft:oak_log")),
            original.searchText(), original.payload());
        var row = this.renderer.row(event, true, false);
        Assertions.assertFalse(plain(row, Locale.ENGLISH).contains("axis"));
        Assertions.assertTrue(GlobalTranslator.render(row, Locale.ENGLISH).toString().contains("axis"));
    }

    @Test
    void testPayloadEntityUuidHoverFollowsDebugPermission() {
        var owner = new CompoundTag();
        owner.putString("uuid", "123e4567-e89b-12d3-a456-426614174501");
        owner.putString("type", "minecraft:player");
        Assertions.assertNull(PaperPayloadDisplay.preview(owner, "new_owner", false).hoverEvent());
        Assertions.assertNotNull(PaperPayloadDisplay.preview(owner, "new_owner", true).hoverEvent());
    }

    @Test
    void testChangeMarkersAndAbsoluteContainerQuantities(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        for (var type : java.util.List.of("block_break", "block_place", "bucket_fill", "bucket_empty",
            "item_drop", "item_pickup", "entity_place", "entity_break")) {
            var verb = java.util.Map.of("block_break", "break", "block_place", "place", "bucket_fill", "fill bucket",
                "bucket_empty", "empty bucket", "item_drop", "drop", "item_pickup", "pick up", "entity_place", "place",
                "entity_break", "break").get(type);
            var line = plain(new PaperEventPresenter().present(event(type, new CompoundTag()), false, this.renderer)
                .orElseThrow().summary(), Locale.ENGLISH);
            Assertions.assertTrue(line.startsWith("Alice " + verb + " "), line);
        }
        for (var delta : new int[]{-32, 64, Integer.MIN_VALUE}) {
            var payload = new CompoundTag();
            payload.putInt("amount_delta", delta);
            var content = new PaperEventPresenter().present(event("container_transaction", payload), true, this.renderer).orElseThrow();
            var line = plain(content.summary(), Locale.ENGLISH);
            Assertions.assertTrue(line.startsWith("Alice container change"), line);
            Assertions.assertTrue(line.contains((delta > 0 ? "+" : "-") + Math.abs((long) delta)), line);
            Assertions.assertTrue(plain(content.hover(), Locale.ENGLISH).contains("committed net changes"));
        }
    }

    @Test
    void testBoxStockSearchAndEventDetails(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        var payload = new CompoundTag();
        payload.putString("stock_name", "Shared storage");
        payload.putInt("item_id", 42);
        payload.putInt("before", 32);
        payload.putInt("after", 0);
        payload.putLong("amount_delta", -32);
        payload.putString("cause", "admin_reset_all");
        payload.putString("actor_kind", "console");

        var row = this.renderer.row(boxStock(payload), true, false);
        Assertions.assertTrue(plain(row, Locale.ENGLISH).contains("Console Box stock #42 −32"));
        Assertions.assertTrue(plain(row, Locale.JAPANESE).contains("コンソール Box在庫 #42 −32"));

        var presenter = new PaperEventPresenter();
        var details = presenter.present(boxStock(payload), true, this.renderer).orElseThrow().details();
        var english = details.stream().map(line -> plain(line, Locale.ENGLISH)).toList();
        var japanese = details.stream().map(line -> plain(line, Locale.JAPANESE)).toList();
        Assertions.assertTrue(english.stream().anyMatch(line -> line.contains("Shared storage")));
        Assertions.assertTrue(english.stream().anyMatch(line -> line.contains("32 → 0")));
        Assertions.assertTrue(english.stream().anyMatch(line -> line.contains("Full reset")));
        Assertions.assertTrue(japanese.contains("在庫数：32 → 0"), japanese.toString());
        Assertions.assertTrue(japanese.contains("理由：プレイヤーデータのリセット"), japanese.toString());

        for (var reason : java.util.Map.of("deposit", "預け入れ", "withdraw", "引き出し").entrySet()) {
            payload.putString("cause", reason.getKey());
            var localized = presenter.present(boxStock(payload), true, this.renderer).orElseThrow().details()
                .stream().map(line -> plain(line, Locale.JAPANESE)).toList();
            Assertions.assertTrue(localized.contains("理由：" + reason.getValue()), localized.toString());
        }

        payload.putString("cause", "custom_reset");
        details = presenter.present(boxStock(payload), true, this.renderer).orElseThrow().details();
        Assertions.assertTrue(details.stream().anyMatch(line -> plain(line, Locale.ENGLISH).contains("custom_reset")));
    }

    @Test
    void testStickSummaryRequiresSubscriptionMarker(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        var payload = new CompoundTag();
        payload.putString("action", "box_stick");
        payload.putInt("amount_delta", -16);
        var container = new CompoundTag();
        container.putString("holder_block_type", "test:chest");
        payload.put("container", container);

        var legacyRow = plain(this.renderer.row(stickTransaction(payload), true, false), Locale.ENGLISH);
        Assertions.assertTrue(legacyRow.contains("Alice container change"), legacyRow);
        Assertions.assertFalse(legacyRow.contains("Box Stick"), legacyRow);

        payload.putString("source_event", PaperBoxEventView.STICK);
        var row = this.renderer.row(stickTransaction(payload), true, false);
        var summary = plain(row, Locale.ENGLISH);
        Assertions.assertTrue(summary.contains("Alice Box Stick"), summary);
        Assertions.assertTrue(summary.contains("−16"), summary);
    }

    @Test
    void testZeroContainerDeltaShowsNoQuantity(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        var payload = new CompoundTag();
        payload.putInt("amount_delta", 0);
        var line = plain(new PaperEventPresenter().present(event("container_transaction", payload), false, this.renderer)
            .orElseThrow().summary(), Locale.ENGLISH);
        Assertions.assertFalse(line.contains("+0") || line.contains("-0"), line);
    }

    private static SearchPage.Event stickTransaction(CompoundTag payload) {
        var event = event("container_transaction", payload);
        return new SearchPage.Event(event.eventId(), event.eventType(), event.occurredAt(), event.server(), event.world(),
            event.position(), event.actor(), event.actorName(), Optional.of(Key.key("test:dirt")),
            event.searchText(), event.payload());
    }

    @Test
    void testWorldEditEditShowsCommandRangeAndBlocks(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        var payload = new CompoundTag();
        payload.putString("command", "//replace stone,dirt air");
        payload.putInt("blocks", 1200);
        payload.putInt("min_x", -3);
        payload.putInt("min_y", 60);
        payload.putInt("min_z", 4);
        payload.putInt("max_x", 10);
        payload.putInt("max_y", 70);
        payload.putInt("max_z", 20);

        var content = new PaperEventPresenter().present(worldEdit("edit", payload), true, this.renderer).orElseThrow();
        var summary = plain(content.summary(), Locale.ENGLISH);
        Assertions.assertTrue(summary.contains("WorldEdit edit 1200 blocks"), summary);
        var details = content.details().stream().map(line -> plain(line, Locale.ENGLISH)).toList();
        Assertions.assertTrue(details.contains("Command: //replace stone,dirt air"), details.toString());
        Assertions.assertTrue(details.contains("Range: -3 60 4 → 10 70 20"), details.toString());
    }

    @Test
    void testWorldEditEventsOfEveryOperationAreSupported(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        for (var operation : PaperWorldEditOperation.values()) {
            var payload = new CompoundTag();
            payload.putInt("blocks", 1);
            var content = new PaperEventPresenter().present(worldEdit(operation.eventType(), payload), false, this.renderer);
            Assertions.assertTrue(content.isPresent(), operation.eventType().value());
            Assertions.assertTrue(plain(content.get().summary(), Locale.ENGLISH).contains(operation.eventType().value()));
            // Without a recorded command or range, only the always-present lines are shown.
            Assertions.assertTrue(content.get().details().isEmpty());
        }
    }

    @Test
    void testWorldEditEditWithoutPlayerShowsTheRecordedActorName(@TempDir Path dir) throws Exception {
        LanguageProvider.load(dir, KansokushaCommands.getDefaultMessages());
        var payload = new CompoundTag();
        payload.putString("actor_name", "CONSOLE");
        payload.putInt("blocks", 3);
        var event = worldEdit("edit", payload);
        var withoutActor = new SearchPage.Event(event.eventId(), event.eventType(), event.occurredAt(), event.server(),
            event.world(), event.position(), Optional.empty(), Optional.empty(), event.targetType(),
            event.searchText(), event.payload());

        var content = new PaperEventPresenter().present(withoutActor, false, this.renderer).orElseThrow();

        Assertions.assertTrue(plain(content.summary(), Locale.ENGLISH).contains("CONSOLE WorldEdit edit 3 blocks"));
    }

    @Test
    void testWorldEditEventWithUnknownPayloadGenerationIsNotPresented() {
        var event = worldEdit("edit", new CompoundTag());
        var other = new SearchPage.Event(event.eventId(), event.eventType(), event.occurredAt(), event.server(),
            event.world(), event.position(), event.actor(), event.actorName(), event.targetType(), event.searchText(),
            Optional.of(new StoredPayload(new PayloadGeneration(2), PaperPayloadNbtCodec.encode(new CompoundTag()))));
        Assertions.assertTrue(new PaperEventPresenter().present(other, true, this.renderer).isEmpty());
    }

    private static SearchPage.Event worldEdit(String operation, CompoundTag payload) {
        return worldEdit(Key.key("worldedit", operation), payload);
    }

    private static SearchPage.Event worldEdit(Key eventType, CompoundTag payload) {
        return new SearchPage.Event(UUID.randomUUID(), eventType, NOW, Optional.empty(),
            Optional.of(Key.key("minecraft:overworld")), Optional.of(new BlockPosition(1, 64, 2)),
            Optional.of(new PlayerActor(UUID.randomUUID())), Optional.of("Alice"), Optional.empty(),
            Optional.empty(), Optional.of(new StoredPayload(PayloadGeneration.FIRST, PaperPayloadNbtCodec.encode(payload))));
    }

    private static SearchPage.Event boxStock(CompoundTag payload) {
        return new SearchPage.Event(UUID.randomUUID(), PaperBoxEventView.STOCK_CHANGE, NOW, Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.of(new StoredPayload(PayloadGeneration.FIRST, PaperPayloadNbtCodec.encode(payload))));
    }

    static SearchPage.Event event(String type, CompoundTag payload) {
        return new SearchPage.Event(UUID.randomUUID(), Key.key("kansokusha", type), NOW, Optional.empty(),
            Optional.of(Key.key("minecraft:overworld")), Optional.of(new BlockPosition(1, 64, 2)),
            Optional.of(new PlayerActor(UUID.randomUUID())), Optional.of("Alice"), Optional.of(Key.key("minecraft:stone")),
            Optional.empty(), Optional.of(new StoredPayload(PayloadGeneration.FIRST, PaperPayloadNbtCodec.encode(payload))));
    }

    static String plain(Component value, Locale locale) {
        return PlainTextComponentSerializer.plainText().serialize(GlobalTranslator.render(value, locale));
    }
}
