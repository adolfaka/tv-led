package io.tvled

import android.app.Application
import android.content.Context
import io.tvled.data.SettingsStore
import io.tvled.update.Updates

class App : Application() {
    val store by lazy { SettingsStore(this) }

    override fun onCreate() {
        super.onCreate()
        if (!BuildConfig.DEMO) Updates.init(this) // a demo build must not update itself into a real one
        if (BuildConfig.DEMO) io.tvled.demo.Demo.seed(store)
    }

    companion object {
        fun store(context: Context): SettingsStore = (context.applicationContext as App).store
    }
}
