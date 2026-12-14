package com.zerkinl.board;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

import com.zerkinl.glass.GlassView;

/**
 * Сервис клавиатуры: показывает {@link Deck} и переводит нажатия в текст.
 *
 * <p>Клавиши сами ничего не вводят — они знают только, что нажали. Весь ввод
 * (commitText, стирание, Enter, сдвиг в начале предложения) собран здесь, в
 * одном месте, потому что только сервис видит соединение с полем ввода.
 */
public class GlassBoardService extends InputMethodService implements KeyboardView.Listener {

    private Deck deck;
    private KeyboardView keys;

    @Override
    public View onCreateInputView() {
        GlassView.enabled = true;
        // окно клавиатуры должно быть прозрачным внутри полей плиты
        try {
            getWindow().getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        } catch (Throwable ignored) {
            // тема сама справится
        }
        deck = new Deck(this, false);
        keys = deck.keys();
        keys.setListener(this);

        // если окно клавиатуры заходит под панель навигации, плита не должна
        // уходить под неё: нижний ряд остался бы недоступным
        deck.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                final int bottom;
                if (Build.VERSION.SDK_INT >= 30) {
                    bottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
                } else {
                    bottom = insets.getSystemWindowInsetBottom();
                }
                if (v.getPaddingBottom() != bottom) {
                    v.setPadding(0, 0, 0, bottom);
                }
                return insets;
            }
        });
        return deck;
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        if (keys == null) return;
        // подтип en_US включает английскую раскладку, ru_RU — русскую
        try {
            String lang = getResources().getConfiguration().getLocales().get(0).getLanguage();
            keys.setLanguage("en".equals(lang) ? Layouts.EN : Layouts.RU);
        } catch (Throwable ignored) {
            // старый API — останется последняя раскладка
        }
        keys.setShift(startUpperCase());
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd,
                                  int newSelStart, int newSelEnd,
                                  int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd,
                candidatesStart, candidatesEnd);
        // курсор переставили — заглавная снова зависит от того, что перед ним
        if (keys != null) keys.setShift(startUpperCase());
    }

    @Override
    public void onFinishInputView(boolean finishing) {
        super.onFinishInputView(finishing);
        if (keys != null) keys.stopAll();
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        // в альбомной ориентации клавиатура тоже должна занимать полосу снизу
        return false;
    }

    /** Заглавная нужна в начале поля и после точки. */
    private boolean startUpperCase() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return true;
        CharSequence before = ic.getTextBeforeCursor(2, 0);
        if (before == null || before.length() == 0) return true;
        char c = before.charAt(before.length() - 1);
        return c == '.' || c == '!' || c == '?' || c == '\n';
    }

    // --- что делают клавиши -----------------------------------------------------

    @Override
    public void onText(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        ic.commitText(text, 1);

        if (keys == null || text.length() == 0) return;
        char c = text.charAt(text.length() - 1);
        if (c == '.' || c == '!' || c == '?' || c == '\n') {
            keys.setShift(true);
        } else if (Character.isLetterOrDigit(c)) {
            keys.setShift(false);
        }
    }

    @Override
    public void onBackspace() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence selected = ic.getSelectedText(0);
        if (selected != null && selected.length() > 0) {
            ic.commitText("", 1);
            return;
        }
        // по кодпоинтам: иначе эмодзи и составные буквы разваливаются на части
        ic.deleteSurroundingTextInCodePoints(1, 0);
    }

    /**
     * Enter делает то, что обещает поле: отправляет, ищет, переходит — а если
     * ничего такого в поле нет, просто переносит строку.
     */
    @Override
    public void onEnter() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;

        EditorInfo info = getCurrentInputEditorInfo();
        final int action = info == null
                ? EditorInfo.IME_ACTION_NONE
                : info.imeOptions & EditorInfo.IME_MASK_ACTION;
        final boolean enterAction = info != null
                && (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0;

        if (enterAction && action != EditorInfo.IME_ACTION_NONE
                && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action);
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
        }
    }
}
