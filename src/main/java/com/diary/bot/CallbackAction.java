package com.diary.bot;

/** Дії картки, закодовані в кнопках уже надісланих повідомлень. */
enum CallbackAction {
    EDGE_FIRST("edge-first"),
    EDGE_LAST("edge-last"),
    FOLDER("folder"),
    EXPAND("expand"),
    EXPANDED_ACTIONS("expanded-actions"),
    EXPANDED_CLOSE("expanded-close"),
    MOVE("move"),
    FULL_MOVE("full-move"),
    VIEW("view"),
    ACTIONS("actions"),
    EDIT("edit"),
    FULL_EDIT("full-edit"),
    DELETE("delete"),
    FULL_DELETE("full-delete"),
    LIST("list"),
    UNKNOWN(null);

    private final String wireName;

    CallbackAction(String wireName) {
        this.wireName = wireName;
    }

    String wireName() {
        if (this == UNKNOWN) throw new IllegalStateException("Unknown card action");
        return wireName;
    }

    static CallbackAction fromWire(String value) {
        for (var action : values()) {
            if (value.equals(action.wireName)) return action;
        }
        return UNKNOWN;
    }
}
