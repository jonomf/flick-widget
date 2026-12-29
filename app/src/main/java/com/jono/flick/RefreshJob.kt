package com.jono.flick

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/** Redraws the widget every ~15 minutes so the 2×1's "apps you used last" stay current. */
class RefreshJob : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        runCatching { WidgetRenderer.renderAll(this) }
        runCatching { ZoneLink.requestAll(this) } // zones: ask each app how it stands
        runCatching { HabitLink.requestAll(this) }
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false

    companion object {
        private const val ID = 0xF11C

        fun ensure(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(ID) != null) return
            js.schedule(
                JobInfo.Builder(ID, ComponentName(ctx, RefreshJob::class.java))
                    .setPeriodic(15 * 60 * 1000L)
                    .build(),
            )
        }

        /** The last Flick widget of one kind was removed: stop, unless another kind is still there. */
        fun cancelIfUnused(ctx: Context) {
            val mgr = android.appwidget.AppWidgetManager.getInstance(ctx)
            val any = listOf(FlickWidget::class.java, ZonesWidget::class.java, TouchWidget::class.java)
                .any { mgr.getAppWidgetIds(ComponentName(ctx, it)).isNotEmpty() }
            if (!any) cancel(ctx)
        }

        private fun cancel(ctx: Context) = ctx.getSystemService(JobScheduler::class.java).cancel(ID)
    }
}
