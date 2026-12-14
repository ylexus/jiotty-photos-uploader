package net.yudichev.googlephotosupload.ui;

import jakarta.inject.Inject;
import jakarta.inject.Provider;
import javafx.stage.Stage;
import net.yudichev.jiotty.common.app.ApplicationLifecycleControl;
import net.yudichev.jiotty.common.inject.BaseLifecycleComponent;
import net.yudichev.jiotty.connector.google.common.AuthorizationBrowser;

import java.util.ResourceBundle;

import static com.google.common.base.Preconditions.checkNotNull;
import static javafx.application.Platform.runLater;
import static javafx.stage.Modality.APPLICATION_MODAL;

final class UiAuthorizationBrowser extends BaseLifecycleComponent implements AuthorizationBrowser {
    private final Provider<MainScreenController> mainScreenControllerProvider;
    private final Provider<JavafxApplicationResources> javafxApplicationResourcesProvider;
    private final ApplicationLifecycleControl applicationLifecycleControl;
    private final ResourceBundle resourceBundle;
    private final DialogFactory dialogFactory;
    private Dialog dialog;

    @Inject
    UiAuthorizationBrowser(Provider<MainScreenController> mainScreenControllerProvider,
                           Provider<JavafxApplicationResources> javafxApplicationResourcesProvider,
                           DialogFactory dialogFactory,
                           ApplicationLifecycleControl applicationLifecycleControl,
                           ResourceBundle resourceBundle) {
        this.dialogFactory = checkNotNull(dialogFactory);
        this.mainScreenControllerProvider = checkNotNull(mainScreenControllerProvider);
        this.javafxApplicationResourcesProvider = checkNotNull(javafxApplicationResourcesProvider);
        this.applicationLifecycleControl = checkNotNull(applicationLifecycleControl);
        this.resourceBundle = checkNotNull(resourceBundle);
    }

    @Override
    public void browse(String url) {
        runLater(() -> {
            if (dialog == null) {
                dialog = dialogFactory.create(resourceBundle.getString("uiAuthorisationBrowserTitle"), "LoginDialog.fxml", this::customizeLoginDialog);
            }

            dialog.show();
            dialog.<LoginDialogController>controller().load(url);
            // load() fills in texts that change the dialog's height, and the user cannot resize it
            dialog.sizeToScene();
        });
    }

    @Override
    protected void doStart() {
        runLater(() -> {
            closeDialog();
            mainScreenControllerProvider.get().toFolderSelectionMode();
            // only after signing in: on an ordinary start the user may have switched to another app meanwhile
            if (dialog != null) {
                bringMainWindowForward();
            }
        });
    }

    @Override
    protected void doStop() {
        runLater(this::closeDialog);
    }

    /// The user has just signed in in their browser, which has the focus. The operating system may not let the app take it, but putting the window
    /// on top at least shows them where to carry on.
    private void bringMainWindowForward() {
        var primaryStage = javafxApplicationResourcesProvider.get().primaryStage();
        primaryStage.setIconified(false);
        primaryStage.toFront();
        primaryStage.requestFocus();
    }

    private void customizeLoginDialog(Stage dialog) {
        dialog.setResizable(false);
        dialog.initModality(APPLICATION_MODAL);
        dialog.setOnCloseRequest(event -> {
            applicationLifecycleControl.initiateShutdown();
            event.consume();
        });
    }

    private void closeDialog() {
        if (dialog != null) {
            dialog.close();
        }
    }
}
