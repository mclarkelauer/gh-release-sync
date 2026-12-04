package io.github.mclarkelauer.ghreleasesync.di

import android.content.Context
import androidx.room.Room
import dagger.Binds
import dagger.MapKey
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import io.github.mclarkelauer.ghreleasesync.BuildConfig
import io.github.mclarkelauer.ghreleasesync.auth.GitHubOAuthApi
import io.github.mclarkelauer.ghreleasesync.data.local.AppDatabase
import io.github.mclarkelauer.ghreleasesync.data.local.TrackedRepoDao
import io.github.mclarkelauer.ghreleasesync.data.remote.AuthInterceptor
import io.github.mclarkelauer.ghreleasesync.data.remote.github.GitHubApi
import io.github.mclarkelauer.ghreleasesync.data.remote.github.GitHubSource
import io.github.mclarkelauer.ghreleasesync.data.source.ReleaseSource
import io.github.mclarkelauer.ghreleasesync.domain.model.SourceType
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import javax.inject.Named
import javax.inject.Singleton

@MapKey
annotation class SourceKey(val value: SourceType)

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    /** Plain client for file downloads (no API headers on asset URLs, which redirect to a CDN). */
    @Provides @Singleton @Named("download")
    fun downloadClient(): OkHttpClient = OkHttpClient.Builder().followRedirects(true).build()

    @Provides @Singleton @Named("api")
    fun apiClient(auth: AuthInterceptor): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(auth)
        .apply {
            if (BuildConfig.DEBUG) addInterceptor(HttpLoggingInterceptor().setLevel(HttpLoggingInterceptor.Level.BASIC))
        }
        .build()

    @Provides @Singleton
    fun gitHubApi(@Named("api") client: OkHttpClient): GitHubApi = Retrofit.Builder()
        .baseUrl("https://api.github.com/")
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(GitHubApi::class.java)

    @Provides @Singleton
    fun gitHubOAuthApi(@Named("download") client: OkHttpClient): GitHubOAuthApi = Retrofit.Builder()
        .baseUrl("https://github.com/")
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(GitHubOAuthApi::class.java)
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "gh-release-sync.db").build()

    @Provides
    fun trackedRepoDao(db: AppDatabase): TrackedRepoDao = db.trackedRepoDao()
}

/** Register each forge here. New sources = one more @Binds @IntoMap entry. */
@Module
@InstallIn(SingletonComponent::class)
abstract class SourceModule {
    @Binds @IntoMap @SourceKey(SourceType.GITHUB)
    abstract fun github(source: GitHubSource): ReleaseSource
}
