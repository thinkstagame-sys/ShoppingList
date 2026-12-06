package com.shoplist.app

import android.content.Context
import com.journeyapps.barcodescanner.CaptureActivity
import com.journeyapps.barcodescanner.DecoratedBarcodeView

/** QR scanner locked to portrait, with the camera in the top half of the screen. */
class PortraitCaptureActivity : CaptureActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Lang.wrap(newBase))
    }

    override fun initializeContent(): DecoratedBarcodeView {
        setContentView(R.layout.scan_top_half)
        return findViewById(R.id.scanner)
    }
}
