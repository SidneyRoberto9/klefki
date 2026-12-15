# kotlinx-serialization, CameraX, Compose e coroutines trazem as suas regras (consumer rules); o R8 troca o
# ServiceLoader do cryptography-kotlin por uma chamada direta. Regra nova só entra com um crash que a justifique.

# ML Kit cria cada ComponentRegistrar por reflexão (construtor vazio, lido do manifesto). A regra que vem na
# biblioteca guarda a classe mas não o construtor, e o R8 em modo completo o remove: BarcodeScanning.getClient()
# recebia nulo e o app fechava ao abrir o leitor de QR (reproduzido no emulador, API 36).
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
