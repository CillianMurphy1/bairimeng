package com.personal.xiaomiledger;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.util.Log;

/** Runs scheduled investment quote refreshes outside BroadcastReceiver timeout limits. */
public final class InvestmentSyncJobService extends JobService {
    private static final int JOB_ID = 50022;
    private volatile Thread worker;

    static void enqueue(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        JobScheduler scheduler = (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler == null) return;
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(app, InvestmentSyncJobService.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setOverrideDeadline(5000L)
                .build();
        scheduler.schedule(job);
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (!InvestmentQuoteClient.isAutoSyncEnabled(this)) {
            return false;
        }
        Context app = getApplicationContext();
        Thread t = new Thread(() -> {
            try {
                InvestmentQuoteClient.syncAll(app);
            } catch (RuntimeException e) {
                Log.w("InvestmentSyncJob", "Scheduled investment sync failed", e);
            } finally {
                jobFinished(params, false);
            }
        }, "investment-quote-job");
        worker = t;
        t.start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        Thread t = worker;
        if (t != null) {
            t.interrupt();
        }
        return true;
    }
}
