package com.zerkinl.board;

/**
 * Одна клавиша: подпись, поведение и ширина в «единицах» строки.
 *
 * <p>Клавиши неизменяемы: раскладки собираются один раз и переиспользуются, а
 * состояние (сдвиг, страница) живёт в {@link KeyboardView}.
 */
final class Key {

    /** обычный символ */
    static final int CH = 0;
    /** сдвиг и капс */
    static final int SHIFT = 1;
    /** стирание, с повтором при удержании */
    static final int BACK = 2;
    static final int ENTER = 3;
    static final int SPACE = 4;
    /** цифры и знаки */
    static final int NUM = 5;
    /** обратно к буквам */
    static final int ABC = 6;
    /** смена языка */
    static final int LANG = 7;
    /** вторая страница знаков */
    static final int PAGE = 8;

    final String label;
    final int kind;
    final float w;

    Key(String label, int kind, float w) {
        this.label = label;
        this.kind = kind;
        this.w = w;
    }

    static Key ch(String s) {
        return new Key(s, CH, 1f);
    }

    static Key of(int kind, String label, float w) {
        return new Key(label, kind, w);
    }

    boolean isChar() {
        return kind == CH;
    }
}
