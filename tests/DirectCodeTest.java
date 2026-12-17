package link.dabois;

import java.util.Locale;

public final class DirectCodeTest {
    public static void main(String[] args) {
        for (int n = 0; n < 10000; n++) {
            String pin = String.format(Locale.ROOT, "%04d", n);
            String ip = "26." + (n % 256) + ".134." + (n / 256);
            check(ip, pin);
        }
        check("26.0.0.0", "0000");
        check("26.255.255.255", "9999");
        if (!DirectCode.display(() -> "", "0042").equals("0042")) throw new AssertionError();
        for (String bad : new String[]{"zzzzzzz", "O123456", "123456", "0000000"}) {
            try {
                DirectCode.decode(bad);
                throw new AssertionError(bad);
            } catch (IllegalArgumentException expected) { }
        }
        System.out.println("PASS: direct codes. Example 26.134.82.17 / 4821 = " + DirectCode.encode("26.134.82.17", "4821"));
    }

    private static void check(String ip, String pin) {
        String code = DirectCode.display(() -> ip, pin);
        if (code.length() != 7 || !DirectCode.decode(code).equals(new DirectCode(ip, pin)))
            throw new AssertionError(code);
    }
}
