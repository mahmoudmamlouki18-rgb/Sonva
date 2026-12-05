package com.example.ui.pegel.settings

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

object PegelAboutLinks {
  const val AUTHOR = "Martin Pfeffer"
  const val PEGEL_ENGINE_VERSION = "1.x (SONVA Integrated)"
  const val SITE_LABEL = "celox.io"
  const val SITE_URL = "https://celox.io"
  const val PEGEL_URL = "https://pegel.celox.io"
  const val REPO_LABEL = "github.com/pepperonas/pegel"
  const val REPO_URL = "https://github.com/pepperonas/pegel"
  const val AUTOEQ_LABEL = "github.com/jaakkopasanen/AutoEq"
  const val AUTOEQ_URL = "https://github.com/jaakkopasanen/AutoEq"
  const val LICENSE_NAME = "MIT"
  const val LICENSE_URL = "https://github.com/pepperonas/pegel/blob/main/LICENSE"
  const val CHANGELOG_URL = "https://pegel.celox.io/#changelog"
  const val DONATE_URL =
    "https://www.paypal.com/donate/?hosted_button_id=VDFV2T5Q4V2N8&locale.x=en_US"
}

fun Context.openPegelUrl(url: String): Boolean = runCatching {
  startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
  true
}.getOrDefault(false)
