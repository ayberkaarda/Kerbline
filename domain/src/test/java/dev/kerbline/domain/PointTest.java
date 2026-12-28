package dev.kerbline.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class PointTest {

    @Test
    void oneDegreeOfLatitudeIsAbout111Kilometers() {
        assertThat(new Point(46, 14.5).metersTo(new Point(47, 14.5))).isCloseTo(111_195, within(1.0));
        assertThat(new Point(0, 179.9).metersTo(new Point(0, -179.9))).isCloseTo(22_239, within(1.0));
    }

    @Test
    void placesOutsideOfTheEarthDoNotExist() {
        assertThatThrownBy(() -> new Point(90.1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Point(0, Double.NaN)).isInstanceOf(IllegalArgumentException.class);
    }
}
