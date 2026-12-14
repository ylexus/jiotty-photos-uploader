package net.yudichev.googlephotosupload.ui;

import org.junit.jupiter.api.Test;

import static net.yudichev.googlephotosupload.ui.SupportPaneController.showsPaymentLink;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

final class SupportPaneControllerTest {
    @SuppressWarnings("ConstantValue") // the null case is what the DMG build sees, so it is worth asserting
    @Test
    void showsPaymentLinkEverywhereButTheMacAppStore() {
        assertThat(showsPaymentLink(null), is(true));
        assertThat(showsPaymentLink("msstore"), is(true));
        assertThat(showsPaymentLink("macappstore"), is(false));
    }
}
