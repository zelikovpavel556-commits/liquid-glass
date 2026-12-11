package com.zerkinl.weather;

/**
 * Коды погоды WMO, которыми отвечает Open-Meteo, — в текст и в значок.
 *
 * <p>Значок — эмодзи: он есть в системном шрифте, рисуется одним {@code
 * drawText} и выглядит уместно. Свои иконки на Canvas стоили бы сотни строк
 * ради того же результата.
 */
final class Wmo {

    private Wmo() { }

    static String text(int c) {
        if (c == 0) return "Ясно";
        if (c == 1) return "Малооблачно";
        if (c == 2) return "Переменная облачность";
        if (c == 3) return "Пасмурно";
        if (c == 45 || c == 48) return "Туман";
        if (c == 51 || c == 53 || c == 55) return "Морось";
        if (c == 56 || c == 57) return "Ледяная морось";
        if (c == 61 || c == 63 || c == 65) return "Дождь";
        if (c == 66 || c == 67) return "Ледяной дождь";
        if (c == 71 || c == 73 || c == 75) return "Снег";
        if (c == 77) return "Снежная крупа";
        if (c == 80 || c == 81 || c == 82) return "Ливень";
        if (c == 85 || c == 86) return "Снегопад";
        if (c == 95) return "Гроза";
        if (c == 96 || c == 99) return "Гроза с градом";
        return "Облачно";
    }

    static String icon(int c) {
        if (c == 0) return "☀️";
        if (c == 1) return "🌤";
        if (c == 2) return "⛅";
        if (c == 3) return "☁️";
        if (c == 45 || c == 48) return "🌫";
        if (c == 51 || c == 53 || c == 55) return "🌦";
        if (c == 56 || c == 57) return "🌧";
        if (c == 61 || c == 63 || c == 65) return "🌧";
        if (c == 66 || c == 67) return "🌧";
        if (c == 71 || c == 73 || c == 75) return "❄️";
        if (c == 77) return "🌨";
        if (c == 80 || c == 81 || c == 82) return "🌧";
        if (c == 85 || c == 86) return "🌨";
        if (c == 95 || c == 96 || c == 99) return "⛈";
        return "☁️";
    }

    /** Ночью ясно и малооблачно — луна, а не солнце. */
    static String icon(int c, boolean day) {
        if (!day && (c == 0 || c == 1)) return "🌙";
        return icon(c);
    }
}
