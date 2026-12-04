package com.mikrolink.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** قراءة التنبيهات للواجهة في خيط خلفي وإعادة النتيجة على الخيط الرئيسي. */
public final class AlertRepository {

    private static final String TAG = "AlertRepository";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** ما تحتاجه الرئيسية: أحدث تنبيه غير محلول + عدد غير المقروء. */
    public static final class Home {
        @Nullable
        public final Alert latest;
        public final int unread;

        Home(@Nullable Alert latest, int unread) {
            this.latest = latest;
            this.unread = unread;
        }
    }

    public interface HomeListener {
        void onHome(@NonNull Home home);
    }

    public interface ListListener {
        void onList(@NonNull List<Alert> alerts);
    }

    private AlertRepository() {
    }

    public static void loadHome(@NonNull Context context, @NonNull final HomeListener listener) {
        final Context app = context.getApplicationContext();
        IO.execute(() -> {
            Home home;
            try {
                AlertStore s = AlertStore.get(app);
                home = new Home(s.latestUnresolved(), s.unreadCount());
            } catch (Throwable t) {
                Log.w(TAG, "loadHome failed: " + t.getClass().getSimpleName());
                home = new Home(null, 0);
            }
            final Home result = home;
            MAIN.post(() -> listener.onHome(result));
        });
    }

    /**
     * يحمّل كل التنبيهات من الأحدث. إن كان markRead=true تُعلَّم كمقروءة بعد التحميل
     * (القائمة المُعادة تحتفظ بحالة القراءة السابقة لتمييز الجديد بنقطة).
     */
    public static void loadAll(@NonNull Context context, final boolean markRead,
                               @NonNull final ListListener listener) {
        final Context app = context.getApplicationContext();
        IO.execute(() -> {
            List<Alert> list;
            try {
                AlertStore s = AlertStore.get(app);
                list = s.listAll(500);
                if (markRead) s.markAllRead();
            } catch (Throwable t) {
                Log.w(TAG, "loadAll failed: " + t.getClass().getSimpleName());
                list = new ArrayList<>();
            }
            final List<Alert> result = list;
            MAIN.post(() -> listener.onList(result));
        });
    }
}
