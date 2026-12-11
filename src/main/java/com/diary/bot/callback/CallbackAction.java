package com.diary.bot.callback;

/** Дії картки, закодовані в кнопках уже надісланих повідомлень. */
public enum CallbackAction {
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

    /**
     * Прив’язує дію картки до стабільного рядка, який зберігається в кнопках Telegram.
     *
     * @param wireName стабільне ім’я дії в callback-даних або {@code null} для UNKNOWN
     */
    CallbackAction(String wireName) {
        this.wireName = wireName;
    }

    /**
     * Повертає протокольне ім’я, незалежне від назви константи Java.
     *
     * @return стабільне ім’я для протоколу callback-кнопок
     * @throws IllegalStateException якщо дія є {@code UNKNOWN} і не має протокольного імені
     */
    String wireName() {
        if (this == UNKNOWN) throw new IllegalStateException("Unknown card action");
        return wireName;
    }

    /**
     * Зіставляє протокольний рядок із дією картки.
     *
     * @param value рядок протоколу; очікується ненульове значення
     * @return відповідна дія або {@link #UNKNOWN}, якщо рядок не розпізнано
     * @throws NullPointerException якщо протокольний рядок дорівнює {@code null}
     */
    static CallbackAction fromWire(String value) {
        for (var action : values()) {
            if (value.equals(action.wireName)) return action;
        }
        return UNKNOWN;
    }
}
