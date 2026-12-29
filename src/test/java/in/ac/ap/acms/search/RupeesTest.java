package in.ac.ap.acms.search;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class RupeesTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Rs 500 was paid.                   | ₹500 was paid.
            Rs. 5,000                          | ₹5,000
            Rs 150000 and INR 1,500,000.50     | ₹1,50,000 and ₹15,00,000.50
            5000 rupees were kept              | ₹5,000 were kept
            ₹12345678                          | ₹1,23,45,678
            Rs 2 lakh                          | ₹2 lakh
            In 2026 the offers of 15000 people | In 2026 the offers of 15000 people
            """)
    void amountsAreWrittenTheIndianWay(String text, String expected) {
        assertThat(Mentions.rupees(text)).isEqualTo(expected);
    }
}
