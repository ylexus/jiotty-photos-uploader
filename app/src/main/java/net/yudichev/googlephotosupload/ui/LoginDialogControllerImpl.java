package net.yudichev.googlephotosupload.ui;

import jakarta.inject.Inject;
import jakarta.inject.Provider;
import javafx.event.ActionEvent;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.input.MouseEvent;
import net.yudichev.googlephotosupload.core.CustomCredentialsManager;

import javax.annotation.Nullable;
import java.util.ResourceBundle;

import static com.google.common.base.Preconditions.checkNotNull;
import static net.yudichev.googlephotosupload.ui.PreferencesDialogController.CUSTOM_CREDENTIALS_HELP_URL;

public final class LoginDialogControllerImpl implements LoginDialogController {
    private final CustomCredentialsManager customCredentialsManager;
    private final Provider<JavafxApplicationResources> javafxApplicationResourcesProvider;
    private final Provider<MainScreenController> mainScreenControllerProvider;
    private final ResourceBundle resourceBundle;
    public Label customCredentialsLabel;
    public TextField signInUrlField;
    @Nullable
    private String signInUrl;

    @Inject
    LoginDialogControllerImpl(CustomCredentialsManager customCredentialsManager,
                              Provider<JavafxApplicationResources> javafxApplicationResourcesProvider,
                              Provider<MainScreenController> mainScreenControllerProvider,
                              ResourceBundle resourceBundle) {
        this.customCredentialsManager = checkNotNull(customCredentialsManager);
        this.javafxApplicationResourcesProvider = checkNotNull(javafxApplicationResourcesProvider);
        this.mainScreenControllerProvider = checkNotNull(mainScreenControllerProvider);
        this.resourceBundle = checkNotNull(resourceBundle);
    }

    /// Signing in happens in the user's browser, where their password manager works and they can see the address they sign in at. Google sends the
    /// browser back to the app's loopback address when they are done.
    @Override
    public void load(String url) {
        signInUrl = url;
        signInUrlField.setText(url);
        refreshCustomCredentialsPane();
        openSignInPage();
    }

    public void onOpenSignInPageAgainAction(ActionEvent actionEvent) {
        openSignInPage();
        actionEvent.consume();
    }

    public void onCredentialsConfigureButtonAction(ActionEvent actionEvent) {
        mainScreenControllerProvider.get().openPreferencesAtCustomCredentials();
        actionEvent.consume();
    }

    public void onCredentialsConfigureHelp(MouseEvent mouseEvent) {
        javafxApplicationResourcesProvider.get().hostServices().showDocument(CUSTOM_CREDENTIALS_HELP_URL);
        mouseEvent.consume();
    }

    private void openSignInPage() {
        if (signInUrl != null) {
            javafxApplicationResourcesProvider.get().hostServices().showDocument(signInUrl);
        }
    }

    private void refreshCustomCredentialsPane() {
        customCredentialsLabel.setText(resourceBundle.getString(customCredentialsManager.usingCustomCredentials() ?
                                                                "loginDialogLabelUsingCustomCredentials" : "loginDialogLabelUsingDefaultCredentials"));
    }
}
