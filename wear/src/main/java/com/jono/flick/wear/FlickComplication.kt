package com.jono.flick.wear

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationRequest

/**
 * A button on the watch face that opens the wheel: just the picture, as large as the face draws one.
 * It never changes, so it costs no battery. Text types aren't listed in the manifest: a face
 * that's offered text shows that instead.
 */
open class FlickComplication : ComplicationDataSourceService() {

    override fun onComplicationRequest(request: ComplicationRequest, listener: ComplicationRequestListener) {
        // Straight to the activity: nothing of ours has to run in between.
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, WheelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        listener.onComplicationData(data(request.complicationType, open))
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? = data(type, null)

    /**
     * Always something to show. A slot set up with an earlier version may go on asking for a type the
     * manifest no longer lists, and no answer would leave it blank.
     */
    private fun data(type: ComplicationType, open: PendingIntent?): ComplicationData? {
        val mono = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_wheel)).build()
        // For screen readers only.
        val says = PlainComplicationText.Builder("Open Flick").build()
        val blank = PlainComplicationText.Builder(" ").build()
        return when (type) {
            // PHOTO may fill the slot, cropped to its shape; the picture is round, so nothing is lost.
            ComplicationType.SMALL_IMAGE ->
                SmallImageComplicationData.Builder(SmallImage.Builder(picture(), SmallImageType.PHOTO).build(), says)
                    .setTapAction(open).build()
            ComplicationType.MONOCHROMATIC_IMAGE ->
                MonochromaticImageComplicationData.Builder(mono, says).setTapAction(open).build()
            ComplicationType.SHORT_TEXT ->
                ShortTextComplicationData.Builder(blank, says).setMonochromaticImage(mono).setTapAction(open).build()
            ComplicationType.LONG_TEXT ->
                LongTextComplicationData.Builder(blank, says).setMonochromaticImage(mono).setTapAction(open).build()
            else -> null
        }
    }

    /** The wheel as pixels, so the watch face has nothing to load from this app. */
    private fun picture(): Icon {
        val bmp = Bitmap.createBitmap(PICTURE_PX, PICTURE_PX, Bitmap.Config.ARGB_8888)
        getDrawable(R.drawable.ic_wheel)?.apply {
            setBounds(0, 0, PICTURE_PX, PICTURE_PX)
            draw(Canvas(bmp))
        }
        return Icon.createWithBitmap(bmp)
    }

    private companion object {
        const val PICTURE_PX = 192
    }
}

/** The same as a small icon, for slots that don't take pictures. */
class FlickIconComplication : FlickComplication()

/** After an update: watch faces ask again, or they'd keep what the old version gave them. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        for (c in listOf(FlickComplication::class.java, FlickIconComplication::class.java)) {
            ComplicationDataSourceUpdateRequester.create(ctx, ComponentName(ctx, c)).requestUpdateAll()
        }
    }
}
