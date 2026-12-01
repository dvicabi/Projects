package com.feurstagram.extension;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Bundle;
import android.os.LocaleList;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;

/** Screenshots render the real production widgets; the surrounding shell is a test fixture. */
public final class SmokeUiActivity extends Activity {
    static Locale locale = Locale.ENGLISH;
    static Locale processLocale = Locale.ENGLISH;
    static boolean dark;
    static float fontScale = 1f;
    SmokeNativeBridge.Session session = new SmokeNativeBridge.Session("100");
    android.app.Dialog contentDialog;
    Object contentScreen;
    android.graphics.drawable.Drawable brandingIcon;

    @Override protected void attachBaseContext(Context base) {
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.setLocale(locale);
        config.setLayoutDirection(locale);
        config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        config.fontScale = fontScale;
        super.attachBaseContext(base.createConfigurationContext(config));
    }

    @Override public void onCreate(Bundle state) {
        setTheme(dark ? android.R.style.Theme_Material_NoActionBar
                : android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(state);
        // Android applies its process configuration while launching an Activity.
        // Establish this fixture's requested process default after that step and
        // before constructing any production widget; the runner asserts it later.
        LocaleList.setDefault(new LocaleList(processLocale));
        Locale.setDefault(processLocale);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(getResources().getConfiguration().getLayoutDirection());
        root.setBackgroundColor(dark ? Color.BLACK : Color.WHITE);
        root.setPadding(0, 90, 0, 50);
        TextView label = new TextView(this);
        label.setTextColor(dark ? Color.WHITE : Color.BLACK);
        label.setTextSize(14);
        label.setPadding(24, 16, 24, 16);
        label.setGravity(Gravity.CENTER);
        label.setText("Cabessa Social · Android UI test fixture");
        root.addView(label);
        setContentView(root);
        String scene = getIntent().getStringExtra("scene");
        if ("profile".equals(scene)) {
            ProfileSettingsButton.ButtonView control = new ProfileSettingsButton.ButtonView(this,
                    dark ? Color.WHITE : Color.BLACK, Settings.dp(this,24));
            control.setOnClickListener(view -> Settings.show(this));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Settings.dp(this,48),Settings.dp(this,48));
            params.gravity = Gravity.END;
            params.setMargins(Settings.dp(this,16),Settings.dp(this,16),Settings.dp(this,16),Settings.dp(this,16));
            root.addView(control,params);
        } else if ("inbox".equals(scene)) {
            root.addView(new StoriesTrayRow.Host(this));
        } else if ("branding".equals(scene)) {
            try {
                brandingIcon = getPackageManager().getApplicationIcon(getPackageName());
            } catch (android.content.pm.PackageManager.NameNotFoundException error) { throw new IllegalStateException(error); }
            android.widget.ImageView icon = new android.widget.ImageView(this);
            icon.setImageDrawable(brandingIcon);
            icon.setContentDescription("Cabessa Social app icon");
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(Settings.dp(this,96), Settings.dp(this,96));
            iconParams.gravity = Gravity.CENTER_HORIZONTAL;
            iconParams.topMargin = Settings.dp(this,48);
            root.addView(icon,iconParams);
            TextView name = new TextView(this);
            name.setText("Cabessa Social");
            name.setGravity(Gravity.CENTER);
            name.setTextColor(dark ? Color.WHITE : Color.BLACK);
            name.setTextSize(18);
            name.setPadding(0,Settings.dp(this,16),0,0);
            root.addView(name);
        } else if ("local-source".equals(scene)) {
            // The new production tools are launched explicitly only after real focus.
        } else if ("feed".equals(scene)) {
            getWindow().getDecorView().post(this::showContentFixture);
        } else {
            getWindow().getDecorView().post(() -> Settings.show(this));
        }
    }

    /** Synthetic accounts in the real screen; no native request or production override. */
    private void showContentFixture() {
        try {
            String owner=FollowingNative.owner(FollowingNative.session(this));
            if(!FeedPostState.setFilter(this,owner,false))
                throw new IllegalStateException("Synthetic viewed filter could not be reset");
            for(String id:new String[]{"123","456","789"})
                if(!ScopedContentMutes.set(this,owner,id,null,ScopedContentMutes.Target.BOTH,false))
                    throw new IllegalStateException("Synthetic choices could not be reset");
            if(!ScopedContentMutes.set(this,owner,"123","example_profile",ScopedContentMutes.Target.FEED,true)
                    ||!ScopedContentMutes.set(this,owner,"456","second_profile",ScopedContentMutes.Target.STORY,true)
                    ||!ScopedContentMutes.set(this,owner,"789","third_profile",ScopedContentMutes.Target.BOTH,true))
                throw new IllegalStateException("Synthetic selections could not be saved");
            Class<?> type=Class.forName("com.feurstagram.extension.FeedMuteSettings$Screen");
            java.lang.reflect.Constructor<?> constructor=type.getDeclaredConstructor(Activity.class);
            constructor.setAccessible(true);Object screen=constructor.newInstance(this);
            contentScreen=screen;
            java.lang.reflect.Field loaderField=type.getDeclaredField("loader");loaderField.setAccessible(true);
            FollowingAccountLoader loader=(FollowingAccountLoader)loaderField.get(screen);
            if(!loader.directory.append(null,java.util.Arrays.asList(
                    new FollowingDirectory.Account("123","example_profile"),
                    new FollowingDirectory.Account("456","second_profile"),
                    new FollowingDirectory.Account("789","third_profile")),null,false))
                throw new IllegalStateException("Synthetic following directory could not be seeded");
            java.lang.reflect.Method show=type.getDeclaredMethod("show");show.setAccessible(true);show.invoke(screen);
            java.lang.reflect.Field dialogField=type.getDeclaredField("dialog");dialogField.setAccessible(true);
            contentDialog=(android.app.Dialog)dialogField.get(screen);
        } catch(ReflectiveOperationException error) {
            throw new IllegalStateException("Real content screen fixture contract changed",error);
        }
    }
}
