package link.dabois;

import java.util.Locale;
import java.util.function.Supplier;

/** Fixed-width Base58, excluding visually ambiguous 0/O and I/l. */
record DirectCode(String ip, String pin) {
    private static final String ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";

    static String display(Supplier<String> vip, String pin) {
        if (vip == null) return pin;
        String ip = vip.get();
        if (ip == null || ip.isBlank()) return pin;
        try {
            return encode(ip, pin);
        } catch (IllegalArgumentException unavailable) {
            return pin;
        }
    }

    static String encode(String ip, String pin) {
        if (!ip.matches("26(?:[.](?:0|[1-9][0-9]{0,2})){3}") || !pin.matches("[0-9]{4}"))
            throw new IllegalArgumentException("Invalid OpenRad IP or PIN.");
        long value = 0;
        for (String part : ip.substring(3).split("[.]")) {
            int octet = Integer.parseInt(part);
            if (octet > 255) throw new IllegalArgumentException("Invalid OpenRad IP.");
            value = (value << 8) | octet;
        }
        value = value * 10000 + Integer.parseInt(pin);
        char[] digits = new char[7];
        for (int i = digits.length - 1; i >= 0; i--) {
            digits[i] = ALPHABET.charAt((int) (value % ALPHABET.length()));
            value /= ALPHABET.length();
        }
        return new String(digits);
    }

    static DirectCode decode(String text) {
        if (text.length() != 7) throw new IllegalArgumentException("Expected seven characters.");
        long value = 0;
        for (char c : text.toCharArray()) {
            int digit = ALPHABET.indexOf(c);
            if (digit < 0) throw new IllegalArgumentException("Check the code. Direct codes exclude 0, O, I and l.");
            value = value * ALPHABET.length() + digit;
        }
        int ip = (int) (value / 10000);
        if (ip > 0xffffff) throw new IllegalArgumentException("Invalid direct code. Check capitalization.");
        return new DirectCode("26." + (ip >> 16) + "." + ((ip >> 8) & 255) + "." + (ip & 255),
                String.format(Locale.ROOT, "%04d", value % 10000));
    }
}
