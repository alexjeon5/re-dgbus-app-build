package net.hanggok.dgbus.platform

/** [size] bytes from the platform's cryptographic random source (login `state`). */
internal expect fun secureRandomBytes(size: Int): ByteArray
