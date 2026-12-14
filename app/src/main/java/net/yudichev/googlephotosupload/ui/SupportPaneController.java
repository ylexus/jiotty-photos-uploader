package net.yudichev.googlephotosupload.ui;

import jakarta.inject.Inject;
import jakarta.inject.Provider;
import javafx.event.ActionEvent;
import javafx.scene.layout.FlowPane;

import javax.annotation.Nullable;

import static com.google.common.base.Preconditions.checkNotNull;
import static net.yudichev.googlephotosupload.ui.VersionCheck.DISTRIBUTION_PROPERTY;
import static net.yudichev.googlephotosupload.ui.VersionCheck.MAC_APP_STORE_DISTRIBUTION;

public final class SupportPaneController {
    private final Provider<JavafxApplicationResources> javafxApplicationResourcesProvider;
    public FlowPane paymentPane;

    @Inject
    SupportPaneController(Provider<JavafxApplicationResources> javafxApplicationResourcesProvider) {
        this.javafxApplicationResourcesProvider = checkNotNull(javafxApplicationResourcesProvider);
    }

    public void initialize() {
        if (!showsPaymentLink(System.getProperty(DISTRIBUTION_PROPERTY))) {
            paymentPane.setVisible(false);
            paymentPane.setManaged(false);
        }
    }

    /// The Mac App Store does not allow links to payments outside it.
    static boolean showsPaymentLink(@Nullable String distribution) {
        return !MAC_APP_STORE_DISTRIBUTION.equals(distribution);
    }

    public void onPaymentLinkAction(ActionEvent actionEvent) {
        openUrl("https://paypal.me/yudichev");
        actionEvent.consume();
    }

    public void onReportIssueAction(ActionEvent actionEvent) {
        openUrl("https://github.com/ylexus/jiotty-photos-uploader/issues");
        actionEvent.consume();
    }

    private void openUrl(String s) {
        javafxApplicationResourcesProvider.get().hostServices().showDocument(s);
    }
}
