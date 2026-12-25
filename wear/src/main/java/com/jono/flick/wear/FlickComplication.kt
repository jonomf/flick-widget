package com.jono.flick.wear

import android.app.PendingIntent
import android.content.Intent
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
import androidx.wear.watchface.complications.datasource.ComplicationRequest

/** A button on the watch face that opens the wheel. It never changes, so it costs no battery. */
class FlickComplication : ComplicationDataSourceService() {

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

    private fun data(type: ComplicationType, open: PendingIntent?): ComplicationData? {
        val icon = Icon.createWithResource(this, R.drawable.ic_wheel)
        val mono = MonochromaticImage.Builder(icon).build()
        val name = PlainComplicationText.Builder("Flick").build()
        val says = PlainComplicationText.Builder("Open Flick").build()
        return when (type) {
            ComplicationType.MONOCHROMATIC_IMAGE ->
                MonochromaticImageComplicationData.Builder(mono, says).setTapAction(open).build()
            ComplicationType.SMALL_IMAGE ->
                SmallImageComplicationData.Builder(SmallImage.Builder(icon, SmallImageType.ICON).build(), says)
                    .setTapAction(open).build()
            ComplicationType.SHORT_TEXT ->
                ShortTextComplicationData.Builder(name, says).setMonochromaticImage(mono).setTapAction(open).build()
            ComplicationType.LONG_TEXT ->
                LongTextComplicationData.Builder(PlainComplicationText.Builder("What are you doing?").build(), says)
                    .setMonochromaticImage(mono).setTapAction(open).build()
            else -> null
        }
    }
}
