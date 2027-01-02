package uk.co.coxsim.traintimes

import AccessDenied
import DeviceStore
import Offline
import RailTransport
import android.content.Context
import android.util.AtomicFile
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import java.io.*
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

private const val API="https://commute-2v3nnmcvga-nw.a.run.app/api/"

class CloudRun(private val user:FirebaseUser): RailTransport {
    override suspend fun fetch(path:String,body:String?):String=withContext(Dispatchers.IO){
        val token=try { user.getIdToken(false).await().token ?: throw AccessDenied() }
            catch(e:com.google.firebase.FirebaseNetworkException){ throw Offline() }
        val connection=URL(API+path).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects=false
            connection.connectTimeout=8000
            connection.readTimeout=18000
            connection.setRequestProperty("Authorization","Bearer $token")
            if(body!=null){
                connection.requestMethod="PUT"
                connection.doOutput=true
                connection.setRequestProperty("Content-Type","application/json")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            when(connection.responseCode){
                401,403 -> throw AccessDenied()
                408,429,in 500..599 -> throw Offline()
                in 200..299 -> connection.inputStream.bufferedReader().use { it.readText() }
                else -> error("Unexpected server response")
            }
        }catch(e:IOException){throw Offline()}
        finally {connection.disconnect()}
    }
}

// Each signed-in user has a separate app-private, non-backed-up cache. No tokens are stored here.
class LocalFiles(context:Context,account:String):DeviceStore {
    private fun digest(value:String)=MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }
    private val root=File(context.noBackupFilesDir,digest(account))
    private val dispatcher=Dispatchers.IO.limitedParallelism(1)
    private fun expired(f:File)=runCatching {
        DataInputStream(f.inputStream()).use { it.readLong()<=System.currentTimeMillis() }
    }.getOrDefault(true)

    override suspend fun read(key:String):String?=withContext(dispatcher){
        val f=File(root,digest(key))
        if(!f.exists() || expired(f)) {f.delete();return@withContext null}
        DataInputStream(f.inputStream()).use { it.readLong();it.readBytes().decodeToString() }
    }
    override suspend fun write(key:String,body:String,expires:Long)=withContext(dispatcher){
        root.mkdirs()
        root.listFiles()?.filter { expired(it) }?.forEach { it.delete() }
        val file=AtomicFile(File(root,digest(key)))
        val stream=file.startWrite()
        try {
            DataOutputStream(stream).apply { writeLong(expires);write(body.toByteArray());flush() }
            file.finishWrite(stream)
        } catch(e:IOException){file.failWrite(stream);throw e}
    }
    suspend fun clear()=withContext(dispatcher){root.deleteRecursively()}
}
