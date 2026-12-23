// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import de.wg.fructus.ui.TourController

/** Holds the running tour across rotation. */
class TourViewModel(application: Application) : AndroidViewModel(application) {
    val tour = TourController(application.getSharedPreferences("tour", Context.MODE_PRIVATE))
}
