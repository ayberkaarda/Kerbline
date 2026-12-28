package dev.kerbline.server.live;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.OptionalLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * The secret part of a link for one recipient: the number of the order, signed. So nothing has to be stored, and nobody
 * can guess the link of a neighbour.
 */
@Component
class TrackingLinks {

    private static final String ALGORITHM = "HmacSHA256";
    private static final int BYTES = 16;
    private static final int DIGITS = 19;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final SecretKeySpec key;

    TrackingLinks(LiveSettings settings) {
        this.key = new SecretKeySpec(settings.secret().getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    String token(long order) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            byte[] signature = mac.doFinal(("tracking:" + order).getBytes(StandardCharsets.UTF_8));
            return order + "." + ENCODER.encodeToString(Arrays.copyOf(signature, BYTES));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The order of a token, or nothing if it is not one of ours. */
    OptionalLong order(String token) {
        int dot = token.indexOf('.');
        if (dot < 1 || dot > DIGITS || !token.substring(0, dot).chars().allMatch(c -> c >= '0' && c <= '9')) {
            return OptionalLong.empty();
        }
        long order;
        try {
            order = Long.parseLong(token.substring(0, dot));
        } catch (NumberFormatException _) {
            // The largest numbers with so many digits.
            return OptionalLong.empty();
        }
        boolean isOurs = MessageDigest.isEqual(
                token(order).getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8));
        return isOurs ? OptionalLong.of(order) : OptionalLong.empty();
    }
}
