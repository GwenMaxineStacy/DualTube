package com.liskovsoft.smartyoutubetv2.common.captions;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.Toast;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import androidx.core.content.FileProvider;
import com.liskovsoft.appupdatechecker2.other.SettingsManager;
import com.liskovsoft.sharedutils.okhttp.CaptionNetwork;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;

public final class QuietUpdates implements Application.ActivityLifecycleCallbacks {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static final int MAX_SIZE = 256 * 1024 * 1024;
    private final Application app;
    private final SettingsManager settings;
    private final UpdatePolicy policy;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final File ready;
    private final File partial;
    private Activity current;
    private int started;
    private volatile long session;
    private volatile long downloadedIn = -1;
    private long stoppedAt;
    private boolean requested;
    private boolean returningFromInstaller;
    private long checking;
    private static QuietUpdates instance;
    private boolean choosing;

    public static void history(Context context) {
        QuietUpdates updater = instance;
        if (updater == null || updater.current == null) {
            if (context != null) Toast.makeText(context, "请使用 DualTube 正式签名版检查更新", Toast.LENGTH_LONG).show();
            return;
        }
        updater.showHistory(updater.current);
    }

    private void showHistory(Activity host) {
        if (choosing || host.isFinishing()) return;
        choosing = true;
        AlertDialog loading = new AlertDialog.Builder(host).setTitle("DualTube · 历史版本")
                .setMessage("正在获取版本列表…").setNegativeButton("取消", null).show();
        loading.setOnDismissListener(dialog -> choosing = false);
        WORK.execute(() -> {
            try {
                String installed = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
                List<UpdatePolicy.Release> releases = releases(client(), true);
                String[] labels = new String[releases.size()];
                for (int index = 0; index < labels.length; index++) {
                    String version = releases.get(index).version;
                    int order = UpdatePolicy.compare(version, installed);
                    labels[index] = version + (order == 0 ? "   当前版本" : order < 0 ? "   回装" : "   更新");
                }
                main.post(() -> {
                    if (!loading.isShowing() || host != current) return;
                    if (labels.length == 0) {
                        loading.setMessage("暂无适用于本应用的 114514 版本");
                        return;
                    }
                    loading.setOnDismissListener(null);
                    loading.dismiss();
                    AlertDialog list = new AlertDialog.Builder(host).setTitle("DualTube · 历史版本 · 114514")
                            .setItems(labels, (dialog, index) -> confirm(host, installed, releases.get(index)))
                            .setNegativeButton("关闭", null).show();
                    list.setOnDismissListener(dialog -> choosing = false);
                    list.getListView().requestFocus();
                    list.getListView().setSelection(0);
                });
            } catch (Exception failure) {
                main.post(() -> loading.setMessage("无法获取版本列表，请稍后重试"));
            }
        });
    }

    private void confirm(Activity host, String installed, UpdatePolicy.Release release) {
        if (installed.equals(release.version)) {
            Toast.makeText(host, "已安装此版本", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean older = UpdatePolicy.compare(release.version, installed) < 0;
        String risk = older ? "\n\n旧版可能缺少安全修复，无法读取新版数据，或导致设置丢失、应用闪退。请先备份。开启自动更新时可能再次升级。" : "";
        AlertDialog prompt = new AlertDialog.Builder(host).setTitle(older ? "确认回装旧版？" : "确认更新？")
                .setMessage("当前版本  " + installed + "\n目标版本  " + release.version + risk)
                .setNegativeButton("取消", null)
                .setPositiveButton(older ? "了解风险，继续回装" : "下载并安装", (dialog, button) -> manual(host, release))
                .show();
        prompt.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();
    }

    private void manual(Activity host, UpdatePolicy.Release release) {
        AlertDialog progress = new AlertDialog.Builder(host).setTitle("DualTube " + release.version)
                .setMessage("正在下载并验证签名…").setNegativeButton("取消", null).show();
        WORK.execute(() -> {
            File file = new File(app.getCacheDir(), "manual-" + release.version + ".apk");
            boolean success = download(client(), release, file, true);
            main.post(() -> {
                if (host != current || !progress.isShowing()) return;
                if (!success) {
                    progress.setMessage("下载失败或安装包校验未通过，请稍后重试。");
                    return;
                }
                progress.dismiss();
                ready.delete();
                requested = true;
                try {
                    openInstaller(host, file);
                } catch (RuntimeException failure) {
                    Toast.makeText(host, "无法打开系统安装器", Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    public interface Result {
        void complete(File apk, boolean failed);
    }

    public static boolean check(Result result) {
        QuietUpdates updater = instance;
        if (updater == null || !updater.enabled()) return false;
        WORK.execute(() -> {
            try {
                if (updater.enabled()) updater.run(0);
                File apk = updater.ready.exists() ? updater.ready : null;
                updater.main.post(() -> result.complete(apk, false));
            } catch (Exception error) {
                updater.main.post(() -> result.complete(null, true));
            }
        });
        return true;
    }

    public static void register(Application app) {
        if ((app.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) return;
        String name = app.getPackageName();
        try {
            if (code(app.getPackageManager().getPackageInfo(name, 0)) != UpdatePolicy.CODE) return;
        } catch (PackageManager.NameNotFoundException missing) {
            return;
        }
        if (UpdatePolicy.MOBILE.equals(name) || UpdatePolicy.STABLE.equals(name) || UpdatePolicy.BETA.equals(name)) {
            instance = new QuietUpdates(app);
            app.registerActivityLifecycleCallbacks(instance);
        }
    }

    private QuietUpdates(Application app) {
        this.app = app;
        settings = new SettingsManager(app);
        policy = new UpdatePolicy(app.getPackageName(), Build.VERSION.SDK_INT >= 21 &&
                "arm64-v8a".equals(Build.SUPPORTED_ABIS[0]));
        ready = new File(app.getCacheDir(), "verified-update.apk");
        partial = new File(app.getCacheDir(), "pending-update.apk");
    }

    private boolean enabled() {
        return settings.getMinIntervalMs() > 0;
    }

    public static void retry() {
        QuietUpdates updater = instance;
        if (updater == null || !updater.enabled()) return;
        long opened = updater.session;
        WORK.execute(() -> {
            try {
                if (updater.enabled() && !updater.ready.exists()) updater.run(opened);
            } catch (Exception ignored) {
            }
        });
    }

    @Override public void onActivityStarted(Activity activity) {
        if (started++ == 0 && !returningFromInstaller && (session == 0 || SystemClock.elapsedRealtime() - stoppedAt > 1000)) {
            session++;
            requested = false;
        }
    }

    @Override public void onActivityResumed(Activity activity) {
        returningFromInstaller = false;
        current = activity;
        main.removeCallbacks(launch);
        main.postDelayed(launch, 900);
    }

    private final Runnable launch = () -> {
        long opened = session;
        if (current == null || requested || choosing || checking == opened || !enabled()) return;
        checking = opened;
        WORK.execute(() -> {
            try {
                if (enabled()) run(opened);
            } catch (Exception ignored) {
            }
        });
    };

    private void run(long opened) throws Exception {
        partial.delete();
        if (ready.exists()) {
            if (valid(app, ready, 0)) {
                if (opened > 0 && downloadedIn < opened) main.post(() -> install(opened));
                return;
            }
            ready.delete();
        }
        String installed = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
        OkHttpClient client = client();
        List<UpdatePolicy.Release> rows = releases(client, false);
        if (rows.isEmpty() || UpdatePolicy.compare(rows.get(0).version, installed) <= 0) return;
        if (!download(client, rows.get(0), ready, false)) throw new IOException("Download failed");
        downloadedIn = session;
    }

    private OkHttpClient client() {
        return CaptionNetwork.configure(new OkHttpClient.Builder())
                .followSslRedirects(false).readTimeout(25, TimeUnit.SECONDS).callTimeout(10, TimeUnit.MINUTES).build();
    }

    private List<UpdatePolicy.Release> releases(OkHttpClient client, boolean manual) throws IOException {
        for (String mirror : UpdatePolicy.SOURCES) {
            if (!manual && !enabled()) break;
            try {
                ByteArrayOutputStream manifest = new ByteArrayOutputStream();
                transfer(client, mirror + UpdatePolicy.MANIFEST, manifest, 4 * 1024 * 1024, manual);
                return policy.parse(manifest.toString("UTF-8"));
            } catch (Exception ignored) {
            }
        }
        throw new IOException("No usable release source");
    }

    private boolean download(OkHttpClient client, UpdatePolicy.Release release, File target, boolean manual) {
        for (String mirror : UpdatePolicy.SOURCES) {
            if (!manual && !enabled()) return false;
            try {
                try (FileOutputStream output = new FileOutputStream(partial)) {
                    transfer(client, mirror + release.url, output, MAX_SIZE, manual);
                }
                if (valid(app, partial, release.version) && (manual || enabled()) && partial.renameTo(target)) {
                    return true;
                }
            } catch (Exception ignored) {
            } finally {
                partial.delete();
            }
        }
        return false;
    }

    private void transfer(OkHttpClient client, String url, OutputStream target, int limit, boolean manual) throws IOException {
        try (Response response = client.newCall(new Request.Builder().url(url).build()).execute()) {
            ResponseBody body = response.body();
            if (response.code() != 200 || body == null || body.contentLength() > limit) throw new IOException();
            InputStream stream = body.byteStream();
            byte[] buffer = new byte[65536];
            int total = 0;
            int count;
            while ((count = stream.read(buffer)) != -1) {
                total += count;
                if (total > limit || !manual && !enabled()) throw new IOException();
                target.write(buffer, 0, count);
            }
            if (total == 0 || body.contentLength() >= 0 && total != body.contentLength()) throw new IOException();
        }
    }

    private void install(long opened) {
        if (session != opened || !enabled() || requested || choosing) return;
        if (current == null || current.isFinishing()) {
            checking = 0;
            return;
        }
        try {
            requested = true;
            returningFromInstaller = true;
            openInstaller(current, ready);
        } catch (RuntimeException ignored) {
            returningFromInstaller = false;
        }
    }

    private void openInstaller(Activity host, File file) {
        host.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(
                FileProvider.getUriForFile(app, app.getPackageName() + ".update_provider", file),
                "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }

    public static boolean valid(Context context, File file, int expected) {
        return (expected == 0 || expected == UpdatePolicy.CODE) && valid(context, file, null);
    }

    private static boolean valid(Context context, File file, String selected) {
        try {
            PackageManager manager = context.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
            PackageInfo installed = manager.getPackageInfo(context.getPackageName(), flags);
            PackageInfo apk = manager.getPackageArchiveInfo(file.getAbsolutePath(), flags);
            return apk != null && UpdatePolicy.accepts(installed.packageName, code(installed), signatures(installed),
                    apk.packageName, code(apk), signatures(apk), installed.versionName, apk.versionName, selected);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static long code(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private static Set<Signature> signatures(PackageInfo info) {
        Signature[] values = Build.VERSION.SDK_INT >= 28 ? info.signingInfo.getApkContentsSigners() : info.signatures;
        return new HashSet<>(Arrays.asList(values));
    }

    @Override public void onActivityPaused(Activity activity) {
        if (current == activity) current = null;
    }
    @Override public void onActivityStopped(Activity activity) {
        if (--started == 0) stoppedAt = activity.isChangingConfigurations() ? SystemClock.elapsedRealtime() + 10000 : SystemClock.elapsedRealtime();
    }
    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityDestroyed(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
}
