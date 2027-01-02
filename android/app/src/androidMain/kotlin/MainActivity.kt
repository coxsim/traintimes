package uk.co.coxsim.traintimes

import Commute
import CommuteClient
import Demo
import Login
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.ui.res.painterResource
import androidx.credentials.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.Lifecycle
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await

class MainActivity:ComponentActivity(){
    private val credentials by lazy { CredentialManager.create(this) }
    private suspend fun login(){
        val option=GetSignInWithGoogleOption.Builder(getString(R.string.default_web_client_id)).build()
        val result=credentials.getCredential(this,GetCredentialRequest.Builder().addCredentialOption(option).build())
        val google=GoogleIdTokenCredential.createFrom(result.credential.data)
        FirebaseAuth.getInstance().signInWithCredential(GoogleAuthProvider.getCredential(google.idToken,null)).await()
    }

    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val auth=remember { if(BuildConfig.FIREBASE_READY) FirebaseAuth.getInstance() else null }
            var user by remember { mutableStateOf(auth?.currentUser) }
            var demo by remember { mutableStateOf(!BuildConfig.FIREBASE_READY) }
            var busy by remember { mutableStateOf(false) }
            var issue by remember { mutableStateOf("") }
            val scope=rememberCoroutineScope()
            val scene=painterResource(R.drawable.scene)
            val current=user
            if(current==null && !demo){
                Login(scene,busy,issue,onSignIn={
                    busy=true
                    issue=""
                    scope.launch {
                        try { login();user=auth?.currentUser }
                        catch(e:CancellationException){throw e}
                        catch(_:Exception){issue="Sign-in did not complete. Check your connection and Google account."}
                        finally{busy=false}
                    }
                },onDemo={demo=true})
            } else key(current?.uid,demo) {
                val files=remember { LocalFiles(applicationContext,current?.uid ?: "demo") }
                val client=remember { CommuteClient(if(current!=null) CloudRun(current) else Demo(files),files) }
                val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
                Commute(client,scene,current?.email,demo,state.isAtLeast(Lifecycle.State.STARTED),
                    onLogout=if(auth==null)null else { denied->
                        scope.launch {
                            if(!demo) {
                                auth.signOut()
                                files.clear()
                                runCatching { credentials.clearCredentialState(ClearCredentialStateRequest()) }
                            }
                            issue=if(denied)"Your account does not have access. Choose an authorised Google account." else ""
                            user=null
                            demo=false
                        }
                    })
            }
        }
    }
}
