package com.zerkinl.weather;

/**
 * Города, которые человек добавил.
 *
 * <p>Хранятся в {@code SharedPreferences} одной строкой JSON: список маленький,
 * а возиться с базой ради десятка записей незачем.
 */
final class Cities {

    /** Описание одной точки на карте. */
    static final class City {
        String name;
        String country = "";
        double lat, lon;
        /** это не выбранный город, а координаты телефона */
        boolean me;

        City(String name, double lat, double lon) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
        }

        City(String name, String country, double lat, double lon) {
            this.name = name;
            this.country = country;
            this.lat = lat;
            this.lon = lon;
        }

        boolean same(City o) {
            return o != null && Math.abs(lat - o.lat) < 0.02 && Math.abs(lon - o.lon) < 0.02;
        }

        String title() {
            return country.length() == 0 ? name : name + ", " + country;
        }
    }

    private Cities() {
    }

    /** Два города по умолчанию: приложение не должно открываться пустым. */
    static City[] defaults() {
        return new City[]{
                new City("Москва", "Россия", 55.7558, 37.6173),
                new City("Санкт-Петербург", "Россия", 59.9386, 30.3141),
        };
    }

    /** Ключ кэша: координаты с точностью ~1 км — этого хватает, чтобы не путать города. */
    static String key(City c) {
        return "c" + Math.round(c.lat * 100) + "_" + Math.round(c.lon * 100);
    }
}
