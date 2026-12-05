package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.playback.MediaEngineHolder
import com.example.ui.SonvaApp

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    MediaEngineHolder.ensureServiceStarted(this)
    setContent {
      SonvaApp()
    }
  }
}
