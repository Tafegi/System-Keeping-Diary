package com.diary.bot;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class CallbackDataTest {
    @Test
    void allCardActionsKeepTheirExactWireNames() {
        checkCard(CallbackAction.EDGE_FIRST, "edge-first");
        checkCard(CallbackAction.EDGE_LAST, "edge-last");
        checkCard(CallbackAction.FOLDER, "folder");
        checkCard(CallbackAction.EXPAND, "expand");
        checkCard(CallbackAction.EXPANDED_ACTIONS, "expanded-actions");
        checkCard(CallbackAction.EXPANDED_CLOSE, "expanded-close");
        checkCard(CallbackAction.MOVE, "move");
        checkCard(CallbackAction.FULL_MOVE, "full-move");
        checkCard(CallbackAction.VIEW, "view");
        checkCard(CallbackAction.ACTIONS, "actions");
        checkCard(CallbackAction.EDIT, "edit");
        checkCard(CallbackAction.FULL_EDIT, "full-edit");
        checkCard(CallbackAction.DELETE, "delete");
        checkCard(CallbackAction.FULL_DELETE, "full-delete");
        checkCard(CallbackAction.LIST, "list");
    }

    private void checkCard(CallbackAction action, String name) {
        String literal = "card:9223372036854775807:2147483647:" + name;
        var card = new CallbackData.Card(Long.MAX_VALUE, Integer.MAX_VALUE, action);
        assertArrayEquals(literal.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                card.format().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(card, CallbackData.parseCard(literal));
    }

    @Test
    void preservesNumericParsingAndUnknownActions() {
        assertEquals(new CallbackData.Card(1, 0, CallbackAction.VIEW), CallbackData.parseCard("card:+001:-0:view"));
        for (String value : List.of("", "local", "card:1:0", "card:1:0:view:extra",
                "card:-1:0:view", "card:0:0:view", "card:1:-1:view")) {
            assertNull(CallbackData.parseCard(value));
        }
        assertNull(CallbackData.parseCard(null));
        for (String value : List.of("card::0:view", "card:1::view", "card:9223372036854775808:0:view",
                "card:1:2147483648:view")) {
            assertThrows(NumberFormatException.class, () -> CallbackData.parseCard(value));
        }
        assertEquals(CallbackAction.UNKNOWN, CallbackData.parseCard("card:1:0:").action());
    }

    @Test
    void fixedButtonsAndLocalKeysPreserveTheirFormats() {
        assertEquals(List.of("hide", "collapse", "continue", "discard", "draft:save", "draft:cancel", "snapshot:actions"),
                List.of(CallbackData.HIDE, CallbackData.COLLAPSE, CallbackData.CONTINUE, CallbackData.DISCARD,
                        CallbackData.DRAFT_SAVE, CallbackData.DRAFT_CANCEL, CallbackData.SNAPSHOT_ACTIONS));
        String first = CallbackData.folderKey();
        assertTrue(first.startsWith("folder:"));
        UUID.fromString(first.substring(7));
        assertNotEquals(first, CallbackData.folderKey());
        UUID.fromString(CallbackData.screenKey());
        assertTrue(CallbackData.isFolder("folder:obsolete"));
        assertTrue(CallbackData.requestsCardInputExit("card:broken:edit"));
        assertFalse(CallbackData.requestsCardInputExit("card:1:0:full-edit"));
    }
}
