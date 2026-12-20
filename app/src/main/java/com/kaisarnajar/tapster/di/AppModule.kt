package com.kaisarnajar.tapster.di

import android.content.Context
import com.kaisarnajar.tapster.llm.local.AndroidDeviceInfo
import com.kaisarnajar.tapster.llm.local.DeviceInfo
import com.kaisarnajar.tapster.llm.local.ModelManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides @Singleton
    fun deviceInfo(@ApplicationContext context: Context): DeviceInfo = AndroidDeviceInfo(context)

    @Provides @Singleton
    fun modelManager(@ApplicationContext context: Context, device: DeviceInfo): ModelManager =
        ModelManager(File(context.filesDir, "models"), device)
}
