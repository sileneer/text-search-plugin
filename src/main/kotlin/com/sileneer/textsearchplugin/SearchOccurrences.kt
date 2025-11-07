// src/main/kotlin/com/sileneer/plugin/SearchOccurrences.kt
@file:Suppress("BlockingMethodInNonBlockingContext")

package com.sileneer.plugin

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.nio.charset.MalformedInputException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.stream.Collectors

interface Occurrence {
    val file: Path
    val line: Int    // 1-based
    val offset: Int  // 0-based column within the line
}

private data class OccurrenceImpl(
    override val file: Path,
    override val line: Int,
    override val offset: Int
) : Occurrence

fun searchForTextOccurrences(
    stringToSearch: String,
    directory: Path
): Flow<Occurrence> {
    if (stringToSearch.isEmpty()) return emptyFlow()
    if (!Files.isDirectory(directory)) return emptyFlow()

    return flow {
        // List files deterministically (lexicographic order)
        val files: List<Path> = Files.walk(directory)
            .use { s ->
                s.filter { Files.isRegularFile(it) && Files.isReadable(it) }
                    .sorted()
                    .collect(Collectors.toList())
            }
        if (files.isEmpty()) return@flow

        coroutineScope {
            // Limit concurrency to avoid too many open files; still parallel.
            val permits = (Runtime.getRuntime().availableProcessors() * 2).coerceAtLeast(2)
            val semaphore = Semaphore(permits)

            val tasks = files.map { path ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        searchSingleFile(path, stringToSearch)
                    }
                }
            }

            // Emit in file order for predictability
            for (i in files.indices) {
                val occs = try {
                    tasks[i].await()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    emptyList()
                }
                for (o in occs) emit(o)
            }
        }
    }
}

private fun searchSingleFile(file: Path, needle: String): List<Occurrence> {
    val out = mutableListOf<Occurrence>()
    var lineNo = 0
    try {
        Files.newBufferedReader(file, StandardCharsets.UTF_8).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                lineNo++
                var from = 0
                while (true) {
                    val pos = line.indexOf(needle, from)
                    if (pos < 0) break
                    out += OccurrenceImpl(file, lineNo, pos)
                    from = pos + 1 // allow overlapping matches
                }
            }
        }
    } catch (_: MalformedInputException) {
        // Not UTF-8 text; skip
    } catch (_: IOException) {
        // Unreadable; skip
    }
    return out
}
