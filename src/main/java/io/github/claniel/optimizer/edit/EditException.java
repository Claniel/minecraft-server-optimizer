package io.github.claniel.optimizer.edit;

/** A change that cannot be made safely. Nothing is written when this is thrown. */
public final class EditException extends Exception {
    public EditException(String message) {
        super(message);
    }
}
