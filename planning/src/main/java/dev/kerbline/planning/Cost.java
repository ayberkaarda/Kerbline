package dev.kerbline.planning;

/**
 * What new orders cost, compared to the routes without them. One is a minute on the way, and the others are measured
 * against that.
 *
 * @param riding minutes more on the way
 * @param waiting minutes more in front of a door, half as bad as riding
 * @param delay minutes that accepted orders arrive later, half as bad as riding
 * @param tight minutes that are missing to five spare ones before the end of a promise, twice as bad as riding
 * @param late minutes after the end of the promise, ten times as bad as riding
 */
public record Cost(double riding, double waiting, double delay, double tight, double late) {

    static final double WAITING = 0.5;
    static final double DELAY = 0.5;
    static final double TIGHT = 2;
    static final double LATE = 10;

    /** Less than that before the end of a promise is tight. */
    static final int SPARE_MINUTES = 5;

    public static final Cost NOTHING = new Cost(0, 0, 0, 0, 0);

    /** All of them, weighted. */
    public double total() {
        return riding + WAITING * waiting + DELAY * delay + TIGHT * tight + LATE * late;
    }

    public Cost plus(Cost other) {
        return new Cost(
                riding + other.riding,
                waiting + other.waiting,
                delay + other.delay,
                tight + other.tight,
                late + other.late);
    }

    Cost minus(Cost other) {
        return new Cost(
                riding - other.riding,
                waiting - other.waiting,
                delay - other.delay,
                tight - other.tight,
                late - other.late);
    }
}
