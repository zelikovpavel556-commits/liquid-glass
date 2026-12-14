package com.zerkinl.board;

import java.util.ArrayList;
import java.util.List;

/**
 * Четыре страницы клавиатуры: русская, английская и две с цифрами и знаками.
 *
 * <p>Строки собираются один раз и кэшируются: показывать клавиатуру надо
 * мгновенно, а не строить сорок клавиш на каждый вызов.
 */
final class Layouts {

    static final int RU = 0, EN = 1, SYM = 2, SYM2 = 3;

    private static final String[][] RU_ROWS = {
            {"й", "ц", "у", "к", "е", "н", "г", "ш", "щ", "з", "х", "ъ"},
            {"ф", "ы", "в", "а", "п", "р", "о", "л", "д", "ж", "э"},
            {"я", "ч", "с", "м", "и", "т", "ь", "б", "ю"},
    };

    private static final String[][] EN_ROWS = {
            {"q", "w", "e", "r", "t", "y", "u", "i", "o", "p"},
            {"a", "s", "d", "f", "g", "h", "j", "k", "l"},
            {"z", "x", "c", "v", "b", "n", "m"},
    };

    private static final String[] SYM_ROW1 = {
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "0"};
    private static final String[] SYM_ROW2 = {
            "-", "/", ":", ";", "(", ")", "₽", "&", "\"", "@"};
    private static final String[] SYM_ROW3 = {
            "?", "!", "«", "»", "…", "—", "№"};

    private static final String[] SYM2_ROW1 = {
            "+", "×", "÷", "=", "%", "‰", "°", "±", "∞", "√"};
    private static final String[] SYM2_ROW2 = {
            "[", "]", "{", "}", "<", ">", "~", "^", "|", "\\"};
    private static final String[] SYM2_ROW3 = {
            "№", "#", "$", "€", "£", "¥", "·"};

    private static final List<Key[]>[] CACHE = new List[4];

    private Layouts() {
    }

    static boolean isLetters(int page) {
        return page == RU || page == EN;
    }

    static synchronized List<Key[]> page(int page) {
        final int p = page < 0 || page > 3 ? RU : page;
        if (CACHE[p] != null) return CACHE[p];

        List<Key[]> rows = new ArrayList<>(4);
        if (p == RU) {
            buildLetters(rows, RU_ROWS, "123", Key.NUM);
        } else if (p == EN) {
            buildLetters(rows, EN_ROWS, "123", Key.NUM);
        } else {
            String[][] chars = p == SYM
                    ? new String[][]{SYM_ROW1, SYM_ROW2, SYM_ROW3}
                    : new String[][]{SYM2_ROW1, SYM2_ROW2, SYM2_ROW3};
            for (int r = 0; r < 3; r++) {
                rows.add(chars(chars[r]));
            }
            // третья строка: возврат к буквам и стирание по краям
            Key[] third = rows.get(2);
            Key[] withBack = new Key[third.length + 2];
            withBack[0] = Key.of(Key.ABC, "АБВ", 1.5f);
            System.arraycopy(third, 0, withBack, 1, third.length);
            withBack[withBack.length - 1] = Key.of(Key.BACK, "", 1.5f);
            rows.set(2, withBack);
            // нижняя строка: язык, вторая страница знаков, запятая, пробел, точка
            rows.add(new Key[]{
                    Key.of(Key.LANG, "", 1.2f),
                    Key.of(Key.PAGE, p == SYM ? "ещё" : "1/2", 1.4f),
                    Key.ch(","),
                    Key.of(Key.SPACE, "", 4.2f),
                    Key.ch("."),
                    Key.of(Key.ENTER, "", 1.6f),
            });
        }
        CACHE[p] = rows;
        return rows;
    }

    private static void buildLetters(List<Key[]> rows, String[][] chars, String num, int kind) {
        for (String[] r : chars) {
            rows.add(chars(r));
        }
        Key[] third = rows.get(2);
        Key[] withShift = new Key[third.length + 2];
        withShift[0] = Key.of(Key.SHIFT, "", 1.4f);
        System.arraycopy(third, 0, withShift, 1, third.length);
        withShift[withShift.length - 1] = Key.of(Key.BACK, "", 1.4f);
        rows.set(2, withShift);

        rows.add(new Key[]{
                Key.of(Key.LANG, "", 1.2f),
                Key.of(kind, num, 1.4f),
                Key.ch(","),
                Key.of(Key.SPACE, "", 4.2f),
                Key.ch("."),
                Key.of(Key.ENTER, "", 1.6f),
        });
    }

    private static Key[] chars(String[] src) {
        Key[] row = new Key[src.length];
        for (int i = 0; i < src.length; i++) row[i] = Key.ch(src[i]);
        return row;
    }
}
