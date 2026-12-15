# Sem regras próprias de propósito. kotlinx-serialization, CameraX, ML Kit, Compose e coroutines trazem as suas
# (consumer rules); e o R8 troca o ServiceLoader do cryptography-kotlin por uma chamada direta.
# Verificado olhando mapping.txt/seeds.txt de um assembleRelease sem este arquivo: os $$serializer do cofre e do backup ficam.
# Regra nova só entra com um crash em aparelho que a justifique.
