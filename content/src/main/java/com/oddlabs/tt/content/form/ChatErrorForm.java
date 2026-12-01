package com.oddlabs.tt.content.form;

import com.oddlabs.matchmaking.MatchmakingError;
import com.oddlabs.tt.base.util.Utils;
import com.oddlabs.tt.gui.GUIRoot;
import com.oddlabs.tt.gui.MessageForm;
import java.util.ResourceBundle;

/// Error dialog for matchmaking chat failures.
public final class ChatErrorForm extends MessageForm {
  private static final ResourceBundle bundle = ResourceBundle.getBundle(ChatErrorForm.class.getName());

  private static String i18n(String key, Object... args) {
    return Utils.getBundleString(bundle, key, args);
  }

  private static String getErrorMessage(MatchmakingError error) {
    return i18n(
        switch (error) {
          case CHAT_TOO_MANY_USERS -> "chat_error_too_many_users";
          case CHAT_INVALID_NAME -> "chat_error_invalid_name";
          case CHAT_NO_SUCH_NICK -> "chat_error_no_such_nick";
          default -> throw new IllegalArgumentException("Unexpected chat error: " + error);
        });
  }

  public ChatErrorForm(GUIRoot guiRoot, MatchmakingError error) {
    super(guiRoot, getErrorMessage(error));
  }
}
