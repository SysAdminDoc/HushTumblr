/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.hushtumblr.extension.shared.L10n;
import app.hushtumblr.extension.shared.Utils;
import app.hushtumblr.extension.shared.diagnostics.HookStatus;
import app.hushtumblr.extension.tumblr.settings.FamilyNames;
import app.hushtumblr.extension.tumblr.settings.HushTumblrPreferenceFragment;
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import app.hushtumblr.extension.tumblr.settings.ScreenColors;
import app.hushtumblr.extension.tumblr.settings.Settings;
import app.hushtumblr.extension.tumblr.settings.SpokenLine;

/**
 * Asks before a post goes out with a picture nobody described.
 *
 * <p>Tumblr's editor sends every post through one method. The patch puts {@link #holds} first in
 * it, and while it answers true the method returns and nothing is sent. A bar at the bottom says how
 * many pictures have no description. Post anyway runs the same method again, and those pictures
 * aren't asked about a second time. Nothing here talks to Tumblr.
 */
public final class PictureReminder {
    static final String BAR = "picture_reminder", LINE = "picture_reminder_line",
            ADD = "picture_reminder_add", POST = "picture_reminder_post";
    /** Tumblr's picture in the editor. Kept by name for its parcel. */
    private static final String PICTURE = "com.tumblr.posts.postform.blocks.ImageBlock";
    /**
     * The choices of Tumblr's post menu that put a post where others see it. A draft and a private
     * post are left alone, as Tumblr's own reminder about tags does.
     */
    private static final List<String> SENDS = Arrays.asList("PUBLISH_NOW", "ADD_TO_QUEUE", "SCHEDULE");

    private static WeakReference<Bar> showing = new WeakReference<>(null);
    /** The pictures Post anyway was last tapped for. */
    private static List<WeakReference<Object>> answered = Collections.emptyList();

    private PictureReminder() {}

    /**
     * Injected at the start of the method that sends the editor's post. True holds the post back
     * and shows the bar. [choice] is what the post menu is set to, [blocks] the post's own parts in
     * order, [description] the name of the method a picture answers its description with, and [send]
     * runs the same method again. False with the switch off, paused, or before HushTumblr has its
     * settings. Never throws.
     */
    public static boolean holds(Activity editor, Enum<?> choice, List<?> blocks, String description, Runnable send) {
        if (!Utils.settingsReady()) return false;
        try {
            Bar last = showing.get();
            if (last != null) last.leave();
            if (!PatchFamily.Capability.PICTURE_REMINDER.installed()) return false;
            HookStatus.invoked(FamilyNames.REMIND_IMAGE_DESCRIPTIONS);
            if (!Settings.REMIND_IMAGE_DESCRIPTIONS.get() || !SENDS.contains(choice.name())) return false;
            Pictures pictures = new Pictures(editor, blocks, description);
            List<Object> bare = pictures.bare();
            if (bare.isEmpty() || answered(bare)) return false;
            ViewGroup screen = editor.isFinishing() || editor.isDestroyed() ? null : editor.findViewById(android.R.id.content);
            if (screen == null) return false;
            new Bar(HushTumblrPreferenceFragment.themed(editor), screen, pictures, send).show(bare.size());
            HookStatus.counted(FamilyNames.REMIND_IMAGE_DESCRIPTIONS, "post held");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REMIND_IMAGE_DESCRIPTIONS, "picture check", failure);
            return false;
        }
    }

    private static boolean answered(List<Object> bare) {
        for (Object picture : bare) {
            boolean known = false;
            for (WeakReference<Object> each : answered) known |= each.get() == picture;
            if (!known) return false;
        }
        return true;
    }

    /** The pictures of the post being made, read again each time it matters. */
    private static final class Pictures {
        final Context tumblr;
        final List<?> blocks;
        final String description;

        Pictures(Context tumblr, List<?> blocks, String description) {
            this.tumblr = tumblr;
            this.blocks = blocks;
            this.description = description;
        }

        /** The ones with no description, in the order they're in. Spaces alone don't count as one. */
        List<Object> bare() throws ReflectiveOperationException {
            List<Object> bare = new ArrayList<>();
            for (Object block : new ArrayList<>(blocks)) {
                if (block == null || !block.getClass().getName().equals(PICTURE)) continue;
                Method getter = block.getClass().getMethod(description);
                getter.setAccessible(true);
                String text = AltTextCaptions.description((String) getter.invoke(block));
                if (text == null || stock(text)) bare.add(block);
            }
            return bare;
        }

        /** The word Tumblr's servers put on a picture with no description, which its editor shows as none too. */
        private boolean stock(String text) {
            for (String name : new String[]{"alt_text", "alt_text_gif"}) {
                int id = tumblr.getResources().getIdentifier(name, "string", tumblr.getPackageName());
                if (id != 0 && text.equals(tumblr.getString(id).trim())) return true;
            }
            return false;
        }
    }

    /** The view that draws [picture] in the editor, known by the field it keeps its picture in. */
    private static View drawn(View view, Object picture) throws IllegalAccessException {
        for (Class<?> type = view.getClass(); type != null && !type.getName().startsWith("android"); type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (!field.getType().getName().equals(PICTURE)) continue;
                field.setAccessible(true);
                if (field.get(view) == picture) return view;
            }
        }
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = drawn(group.getChildAt(i), picture);
            if (found != null) return found;
        }
        return null;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** The question over the bottom of the editor. It stays until one of its buttons is tapped or no picture needs one. */
    static final class Bar extends LinearLayout {
        private final ViewGroup screen;
        private final Pictures pictures;
        private final SpokenLine line;
        private final ViewTreeObserver.OnGlobalLayoutListener moved = this::refresh;
        private int said;

        Bar(Context context, ViewGroup screen, Pictures pictures, Runnable send) {
            super(context);
            this.screen = screen;
            this.pictures = pictures;
            setTag(BAR);
            setOrientation(VERTICAL);
            setLayoutDirection(context.getResources().getConfiguration().getLayoutDirection());
            int padding = dp(context, 12);
            setPadding(padding, padding, padding, padding);
            GradientDrawable background = new GradientDrawable();
            background.setColor(ScreenColors.DEFAULT.card);
            background.setCornerRadius(dp(context, 12));
            background.setStroke(dp(context, 1), ScreenColors.DEFAULT.outline);
            setBackground(background);
            setElevation(dp(context, 8));
            // A touch between the words and the buttons stays off the editor underneath.
            setClickable(true);
            setFocusable(false);
            TextView label = new TextView(context);
            label.setTag(LINE);
            label.setTextSize(14);
            label.setTextColor(ScreenColors.DEFAULT.title);
            label.setPaddingRelative(0, dp(context, 8), 0, dp(context, 12));
            line = new SpokenLine(label);
            addView(label);
            LinearLayout buttons = new LinearLayout(context);
            buttons.addView(button(context, POST, L10n.t("Post anyway"), false, () -> postAnyway(send)), share());
            LayoutParams second = share();
            second.setMarginStart(dp(context, 8));
            buttons.addView(button(context, ADD, L10n.t("Add"), true, this::add), second);
            addView(buttons, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        private static LayoutParams share() {
            return new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        }

        private Button button(Context context, String tag, String text, boolean first, Runnable action) {
            Button button = new Button(context);
            button.setTag(tag);
            button.setText(text);
            if (first) ScreenColors.DEFAULT.primaryAction(button);
            else ScreenColors.DEFAULT.secondaryAction(button);
            button.setOnClickListener(ignored -> {
                if (getParent() == null) return;
                leave();
                action.run();
            });
            return button;
        }

        void show(int count) {
            FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
            int gap = dp(getContext(), 12);
            place.setMargins(gap, gap, gap, gap + covered());
            screen.addView(this, place);
            showing = new WeakReference<>(this);
            say(count);
            InputMethodManager keyboard = screen.getContext().getSystemService(InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(screen.getWindowToken(), 0);
        }

        private void say(int count) {
            if (count == said) return;
            said = count;
            line.say(L10n.quantity(getContext(), count, "%1$d picture has no description.", "%1$d pictures have no description."));
        }

        private void postAnyway(Runnable send) {
            List<WeakReference<Object>> these = new ArrayList<>();
            try {
                for (Object picture : pictures.bare()) these.add(new WeakReference<>(picture));
            } catch (ReflectiveOperationException failure) {
                HookStatus.threw(FamilyNames.REMIND_IMAGE_DESCRIPTIONS, "Post anyway", failure);
            }
            answered = these;
            send.run();
        }

        /** Brings the first picture with no description into view, where its own button adds one. */
        private void add() {
            try {
                List<Object> bare = pictures.bare();
                View picture = bare.isEmpty() ? null : drawn(screen, bare.get(0));
                if (picture == null) return;
                picture.requestRectangleOnScreen(new Rect(0, 0, picture.getWidth(), picture.getHeight()));
                picture.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            } catch (Throwable failure) {
                HookStatus.threw(FamilyNames.REMIND_IMAGE_DESCRIPTIONS, "Add", failure);
            }
        }

        /** A description given or a picture taken out while the bar is up changes what it says, or ends it. */
        private void refresh() {
            try {
                int count = pictures.bare().size();
                if (count == 0) {
                    leave();
                    return;
                }
                say(count);
                FrameLayout.LayoutParams place = (FrameLayout.LayoutParams) getLayoutParams();
                int bottom = dp(getContext(), 12) + covered();
                if (place.bottomMargin != bottom) {
                    place.bottomMargin = bottom;
                    setLayoutParams(place);
                }
            } catch (Throwable failure) {
                HookStatus.threw(FamilyNames.REMIND_IMAGE_DESCRIPTIONS, "bar update", failure);
            }
        }

        /** How much of the screen's bottom the phone's own bar or the keyboard covers. */
        private int covered() {
            WindowInsets insets = screen.getRootWindowInsets();
            if (insets == null) return 0;
            int[] at = new int[2];
            screen.getLocationInWindow(at);
            int below = screen.getRootView().getHeight() - at[1] - screen.getHeight();
            return Math.max(0, insets.getSystemWindowInsetBottom() - Math.max(0, below));
        }

        private void leave() {
            line.cancel();
            if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
        }

        // The description box is a window of its own, so this one has its focus back once that closes.
        @Override public void onWindowFocusChanged(boolean focused) {
            super.onWindowFocusChanged(focused);
            if (focused && getParent() != null) refresh();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            getViewTreeObserver().addOnGlobalLayoutListener(moved);
        }

        @Override protected void onDetachedFromWindow() {
            getViewTreeObserver().removeOnGlobalLayoutListener(moved);
            super.onDetachedFromWindow();
            line.cancel();
        }
    }
}
