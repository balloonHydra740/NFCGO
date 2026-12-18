package com.nfcgo.app

import android.nfc.NfcAdapter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.nfcgo.app.data.AppPrefs
import com.nfcgo.app.data.CardRepository
import com.nfcgo.app.attack.M1KeyRing
import com.nfcgo.app.nfc.NfcHub
import com.nfcgo.app.ui.NFCGOApp

class MainActivity : ComponentActivity() {

    private var nfcAdapter: NfcAdapter? = null

    private val readerCallback = NfcAdapter.ReaderCallback { tag ->
        NfcHub.onTagDiscovered(tag, applicationContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        CardRepository.init(applicationContext)
        M1KeyRing.init(applicationContext)
        AppPrefs.init(applicationContext)
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        setContent {
            NFCGOApp()
        }
    }

    override fun onResume() {
        super.onResume()
        nfcAdapter?.enableReaderMode(
            this,
            readerCallback,
            NfcAdapter.FLAG_READER_NFC_A or
                NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NFC_F or
                NfcAdapter.FLAG_READER_NFC_V or
                NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
            null,
        )
    }

    override fun onPause() {
        super.onPause()
        nfcAdapter?.disableReaderMode(this)
    }
}
