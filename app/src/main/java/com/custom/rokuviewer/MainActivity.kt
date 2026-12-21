package com.custom.rokuviewer

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import fi.iki.elonen.NanoHTTPD
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private var server: VideoServer? = null
    private var selectedUri: Uri? = null
    private lateinit var statusText: TextView
    private lateinit var rokuIpInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        rokuIpInput = findViewById(R.id.rokuIpInput)
        statusText = findViewById(R.id.statusText)
        val pickVideoBtn = findViewById<Button>(R.id.pickVideoBtn)
        val castVideoBtn = findViewById<Button>(R.id.castVideoBtn)

        pickVideoBtn.setOnClickListener {
            val intent = Intent(Intent.ACTION_PICK, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            startActivityForResult(intent, 100)
        }

        castVideoBtn.setOnClickListener {
            val rokuIp = rokuIpInput.text.toString().trim()
            val uri = selectedUri
            if (rokuIp.isEmpty() || uri == null) {
                Toast.makeText(this, "Enter Roku IP and pick a video first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            startServerAndCast(rokuIp, uri)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 100 && resultCode == Activity.RESULT_OK) {
            selectedUri = data?.data
            statusText.text = "Video selected: ${selectedUri?.lastPathSegment}"
        }
    }

    private fun getLocalIpAddress(): String {
        val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        val ip = wm.connectionInfo.ipAddress
        return String.format("%d.%d.%d.%d", ip and 0xff, ip shr 8 and 0xff, ip shr 16 and 0xff, ip shr 24 and 0xff)
    }

    private fun startServerAndCast(rokuIp: String, videoUri: Uri) {
        server?.stop()
        server = VideoServer(8080, videoUri).also { it.start() }

        val phoneIp = getLocalIpAddress()
        val videoUrl = "http://$phoneIp:8080/video.mp4"
        statusText.text = "Serving at $videoUrl\nSending to Roku ($rokuIp)..."

        thread {
            try {
                // Uses Roku's Play on Roku (ECP) endpoint
                val encodedUrl = URLEncoder.encode(videoUrl, "UTF-8")
                val ecpUrl = "http://$rokuIp:8060/input/15985?t=v&u=$encodedUrl&k=(null)&videoName=PhoneVideo&videoFormat=mp4"
                val conn = URL(ecpUrl).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                val code = conn.responseCode
                runOnUiThread {
                    statusText.text = if (code in 200..204) {
                        "Casting to Roku TV!"
                    } else {
                        "Roku responded with HTTP $code. Check 'Control by mobile apps' on TV."
                    }
                }
                conn.disconnect()
            } catch (e: Exception) {
                runOnUiThread { statusText.text = "Error: ${e.message}" }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        server?.stop()
    }

    inner class VideoServer(port: Int, private val videoUri: Uri) : NanoHTTPD(port) {
        override fun serve(session: IHTTPSession): Response {
            return try {
                val inputStream: InputStream = contentResolver.openInputStream(videoUri)!!
                newChunkedResponse(Response.Status.OK, "video/mp4", inputStream)
            } catch (e: Exception) {
                newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", e.message)
            }
        }
    }
}
