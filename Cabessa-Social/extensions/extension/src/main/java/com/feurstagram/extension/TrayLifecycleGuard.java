package com.feurstagram.extension;

import android.app.Activity;
import android.view.View;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/** Optional tray callbacks must have a known, live native fragment owner. */
final class TrayLifecycleGuard {
    private TrayLifecycleGuard() {}
    static boolean attached(Object controller) {
        if(controller==null)return false;
        try {
            Class<?> fragment=Class.forName("androidx.fragment.app.Fragment",false,controller.getClass().getClassLoader());
            Object owner=null;
            // Frozen 456 base: LX/07mt; has a single fragment field A0X.
            // Do not guess which owner to use if a later base changes this.
            int count=0;
            for(Class<?> c=controller.getClass();c!=null&&c!=Object.class;c=c.getSuperclass()){
                for(Field field:c.getDeclaredFields()){
                    if(Modifier.isStatic(field.getModifiers())||!fragment.isAssignableFrom(field.getType()))continue;
                    if(++count!=1)return false;
                    field.setAccessible(true);owner=field.get(controller);
                }
            }
            if(count!=1||owner==null||!Boolean.TRUE.equals(fragment.getMethod("isAdded").invoke(owner)))return false;
            Object host=fragment.getMethod("getActivity").invoke(owner);
            Object view=fragment.getMethod("getView").invoke(owner);
            return host instanceof Activity&&!((Activity)host).isFinishing()
                &&!((Activity)host).isDestroyed()&&view instanceof View;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){
            return false;
        }
    }
}
