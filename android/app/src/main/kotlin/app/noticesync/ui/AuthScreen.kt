package app.noticesync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.getValue
import app.noticesync.AuthViewModel

@Composable
fun AuthScreen(
    viewModel: AuthViewModel,
    modifier: Modifier = Modifier,
) {
    val isLoading by viewModel.busy.observeAsState(false)
    val result by viewModel.result.observeAsState()
    val error by viewModel.error.observeAsState()

    val signUpMode = remember { mutableStateOf(false) }
    val email = remember { mutableStateOf("") }
    val password = remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    val emailValid = remember(email.value) { android.util.Patterns.EMAIL_ADDRESS.matcher(email.value.trim()).matches() }
    val invalidEmail = email.value.isNotEmpty() && !emailValid
    androidx.activity.compose.BackHandler(enabled = signUpMode.value && !isLoading) {
        signUpMode.value = false
        passwordVisible = false
    }
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
        ) {
            androidx.compose.foundation.layout.Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "NoticeSync",
                    style = MaterialTheme.typography.headlineMedium,
                )

                if (signUpMode.value) {
                    Text(text = "Create account")
                } else {
                    Text(text = "Welcome back")
                }

                OutlinedTextField(
                    singleLine = true,
                    value = email.value,
                    isError = invalidEmail,
                    supportingText = { if (invalidEmail) Text("Enter a valid email address") },
                    onValueChange = { email.value = it },
                    label = { Text(text = "Email") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    singleLine = true,
                    value = password.value,
                    onValueChange = { password.value = it },
                    label = { Text(text = "Password") },
                    visualTransformation = if (passwordVisible) {
                        androidx.compose.ui.text.input.VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    trailingIcon = {
                        GlassIcon(
                            onClick = { passwordVisible = !passwordVisible },
                        ) {
                            androidx.compose.material3.Icon(
                                imageVector = if (passwordVisible) {
                                    Icons.Filled.Visibility
                                } else {
                                    Icons.Filled.VisibilityOff
                                },
                                contentDescription = if (passwordVisible) {
                                    "Hide password"
                                } else {
                                    "Show password"
                                },
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )


                val isSignUp = signUpMode.value
                val buttonLabel = if (isSignUp) "Create account" else "Sign in"

                GlassButton(
                    onClick = {
                        if (isSignUp) {
                            viewModel.signup(email.value.trim(), password.value)
                        } else {
                            viewModel.login(email.value.trim(), password.value)
                        }
                    },
                    enabled = emailValid && password.value.isNotBlank() && !isLoading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isLoading) {
                        androidx.compose.material3.CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text(text = buttonLabel)
                    }
                }

                error?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                val signUpComplete = result as? app.noticesync.data.AuthResult.SignUpComplete
                if (signUpComplete != null) {
                    Text(
                        text = "Account created — please sign in.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                GlassTextButton(
                    enabled = !isLoading,
                    onClick = { signUpMode.value = !signUpMode.value; passwordVisible = false },
                ) {
                    Text(
                        text = if (isSignUp) "Already have an account? Sign in"
                        else "Create a new account",
                    )
                }
            }
        }
    }
}
