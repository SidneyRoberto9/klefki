package dev.sid.klefki.ui.screens.backup

/** Menor senha aceita no backup (frame 6.2: "12 caracteres ou mais"). */
internal const val MIN_PASSWORD = 12

internal const val TRIVIAL_PASSWORD = "Senha fácil de adivinhar. Misture letras, números e símbolos."

private val COMMON_PASSWORDS = setOf(
    "password1234", "password12345", "password123456", "passwordpassword", "qwertyuiop12", "qwertyuiopas", "asdfghjkl123",
    "1q2w3e4r5t6y", "1qaz2wsx3edc", "senha1234567", "senha12345678", "senhasenhasenha", "mudar1234567", "iloveyou1234",
    "letmein12345", "administrador",
)

// Só o que qualquer um tenta primeiro: poucos caracteres distintos, sequência (123…, abc…, de trás para frente) e as mais comuns.
// ponytail: lista curta e à mão; um dicionário de senhas vazadas só se o modelo de ameaça pedir.
internal fun isTrivialPassword(password: String): Boolean {
    val p = password.lowercase()
    if (p.toSet().size <= 3 || p in COMMON_PASSWORDS) return true
    val digits = p.all { it in '0'..'9' }
    val steps = p.zipWithNext { a, b -> if (digits) (b - a + 10) % 10 else b - a }
    return steps.all { it == 1 } || steps.all { it == if (digits) 9 else -1 }
}

/** O que a validação das duas senhas diz ao formulário de exportar. [progress] vai de 0 a 1 na barra de força. */
internal data class PasswordCheck(val progress: Float, val strong: Boolean, val hint: String, val mismatch: Boolean, val canExport: Boolean, val trivial: Boolean = false)

/**
 * A confirmação só é um erro quando deixa de ser o começo da senha: enquanto o usuário ainda digita ela é só curta
 * (o botão segue desligado, a dica diz "Repita a senha").
 */
internal fun checkPasswords(password: String, confirm: String): PasswordCheck {
    val trivial = password.length >= MIN_PASSWORD && isTrivialPassword(password)
    val strong = password.length >= MIN_PASSWORD && !trivial
    return PasswordCheck(
        progress = (password.length.toFloat() / MIN_PASSWORD).coerceAtMost(1f),
        strong = strong,
        hint = if (trivial) TRIVIAL_PASSWORD else if (strong) "Tamanho OK" else "${password.length} de $MIN_PASSWORD caracteres",
        mismatch = !password.startsWith(confirm),
        canExport = strong && confirm == password,
        trivial = trivial,
    )
}
