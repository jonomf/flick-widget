package com.jono.flick.wear

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationRequest

/**
 * A button on the watch face that opens the wheel: just the picture, as large as the face draws one.
 * It never changes, so it costs no battery. No text types: a face that's offered text shows that instead.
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

    private fun data(type: ComplicationType, open: PendingIntent?): ComplicationData? {
        val icon = Icon.createWithResource(this, R.drawable.ic_wheel)
        // For screen readers only.
        val says = PlainComplicationText.Builder("Open Flick").build()
        return when (type) {
            // PHOTO may fill the slot, cropped to its shape; the picture is round, so nothing is lost.
            ComplicationType.SMALL_IMAGE ->
                SmallImageComplicationData.Builder(SmallImage.Builder(icon, SmallImageType.PHOTO).build(), says)
                    .setTapAction(open).build()
            ComplicationType.MONOCHROMATIC_IMAGE ->
                MonochromaticImageComplicationData.Builder(MonochromaticImage.Builder(icon).build(), says)
                    .setTapAction(open).build()
            else -> null
        }
    }
}

/** The same as a one-color icon (often drawn smaller), for slots that don't take pictures. */
class FlickIconComplication : FlickComplication()
