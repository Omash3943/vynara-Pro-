package com.vineyard.fastgit.app.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.vineyard.fastgit.app.MainActivity
import com.vineyard.fastgit.app.models.CreateFileRequest
import com.vineyard.fastgit.app.models.CreateRepoRequest
import com.vineyard.fastgit.app.models.FileItem
import com.vineyard.fastgit.app.models.Repository
import com.vineyard.fastgit.app.models.User
import com.vineyard.fastgit.app.network.RetrofitClient
import com.vineyard.fastgit.app.utils.AppLogger
import com.vineyard.fastgit.app.utils.DownloadUtils
import com.vineyard.fastgit.app.utils.TokenManager
import com.vineyard.fastgit.app.utils.TransferCompletionEvent
import com.vineyard.fastgit.app.utils.TransferStateHolder
import com.vineyard.fastgit.app.utils.TransferType
import com.vineyard.fastgit.app.utils.ZipUtils
import com.vineyard.fastgit.app.viewmodel.buildFileTreeFromScannedFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipInputStream

class TransferForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null
    private lateinit var notificationManager: NotificationManager
    private lateinit var tokenManager: TokenManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var lastNotifyTimeMs = 0L
    private var lastNotifyPercent = -1

    companion object {
        private const val CHANNEL_ID = "fastgit_transfers"
        private const val CHANNEL_NAME = "FastGit Transfers"
        private const val NOTIFICATION_ID = 4201
        private const val COMPLETION_NOTIFICATION_ID = 4202
        private const val STREAM_BUFFER_SIZE = 64 * 1024 // 64 KB buffer for fast transfers

        const val ACTION_UPLOAD_SINGLE_FILE = "com.vineyard.fastgit.action.UPLOAD_SINGLE_FILE"
        const val ACTION_UPLOAD_ZIP = "com.vineyard.fastgit.action.UPLOAD_ZIP"
        const val ACTION_IMPORT_REPO = "com.vineyard.fastgit.action.IMPORT_REPO"
        const val ACTION_DOWNLOAD_ARTIFACT = "com.vineyard.fastgit.action.DOWNLOAD_ARTIFACT"
        const val ACTION_CANCEL = "com.vineyard.fastgit.action.CANCEL_TRANSFER"

        private const val EXTRA_OWNER = "extra_owner"
        private const val EXTRA_REPO_NAME = "extra_repo_name"
        private const val EXTRA_BRANCH = "extra_branch"
        private const val EXTRA_TARGET_PATH = "extra_target_path"
        private const val EXTRA_FILE_NAME = "extra_file_name"
        private const val EXTRA_URI = "extra_uri"
        private const val EXTRA_IS_DEMO = "extra_is_demo"
        private const val EXTRA_SOURCE_OWNER = "extra_source_owner"
        private const val EXTRA_SOURCE_REPO = "extra_source_repo"
        private const val EXTRA_IS_PRIVATE = "extra_is_private"
        private const val EXTRA_RUN_ID = "extra_run_id"

        fun startSingleFileUpload(
            context: Context,
            owner: String,
            repoName: String,
            branch: String,
            targetPath: String,
            fileUri: Uri,
            fileName: String,
            isDemoMode: Boolean
        ) {
            val intent = Intent(context, TransferForegroundService::class.java).apply {
                action = ACTION_UPLOAD_SINGLE_FILE
                data = fileUri
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(EXTRA_OWNER, owner)
                putExtra(EXTRA_REPO_NAME, repoName)
                putExtra(EXTRA_BRANCH, branch)
                putExtra(EXTRA_TARGET_PATH, targetPath)
                putExtra(EXTRA_FILE_NAME, fileName)
                putExtra(EXTRA_URI, fileUri.toString())
                putExtra(EXTRA_IS_DEMO, isDemoMode)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startZipUpload(
            context: Context,
            owner: String,
            repoName: String,
            branch: String,
            zipUri: Uri,
            isDemoMode: Boolean
        ) {
            val intent = Intent(context, TransferForegroundService::class.java).apply {
                action = ACTION_UPLOAD_ZIP
                data = zipUri
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(EXTRA_OWNER, owner)
                putExtra(EXTRA_REPO_NAME, repoName)
                putExtra(EXTRA_BRANCH, branch)
                putExtra(EXTRA_URI, zipUri.toString())
                putExtra(EXTRA_IS_DEMO, isDemoMode)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startRepoImport(
            context: Context,
            sourceOwner: String,
            sourceRepo: String,
            targetRepoName: String,
            isPrivate: Boolean,
            isDemoMode: Boolean
        ) {
            val intent = Intent(context, TransferForegroundService::class.java).apply {
                action = ACTION_IMPORT_REPO
                putExtra(EXTRA_SOURCE_OWNER, sourceOwner)
                putExtra(EXTRA_SOURCE_REPO, sourceRepo)
                putExtra(EXTRA_REPO_NAME, targetRepoName)
                putExtra(EXTRA_IS_PRIVATE, isPrivate)
                putExtra(EXTRA_IS_DEMO, isDemoMode)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startArtifactDownload(
            context: Context,
            owner: String,
            repoName: String,
            runId: Long,
            isDemoMode: Boolean
        ) {
            val intent = Intent(context, TransferForegroundService::class.java).apply {
                action = ACTION_DOWNLOAD_ARTIFACT
                putExtra(EXTRA_OWNER, owner)
                putExtra(EXTRA_REPO_NAME, repoName)
                putExtra(EXTRA_RUN_ID, runId)
                putExtra(EXTRA_IS_DEMO, isDemoMode)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancelActiveTransfer(context: Context) {
            try {
                val intent = Intent(context, TransferForegroundService::class.java).apply {
                    action = ACTION_CANCEL
                }
                context.startService(intent)
            } catch (_: Exception) {
                TransferStateHolder.clearState()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        tokenManager = TokenManager(applicationContext)
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY

        if (action == ACTION_CANCEL) {
            activeJob?.cancel()
            activeJob = null
            TransferStateHolder.clearState()
            showToast("Transfer cancelled")
            stopSelfForeground()
            return START_NOT_STICKY
        }

        // Cancel any previously running transfer cleanly before starting a new one
        activeJob?.cancel()
        lastNotifyTimeMs = 0L
        lastNotifyPercent = -1

        val initialIsUpload = action != ACTION_DOWNLOAD_ARTIFACT
        val initialTitle = when (action) {
            ACTION_IMPORT_REPO -> "Importing Repository Files"
            ACTION_UPLOAD_ZIP -> "Uploading Android Project ZIP"
            ACTION_UPLOAD_SINGLE_FILE -> "Uploading File"
            else -> "Downloading Artifacts"
        }

        enterForeground(
            buildProgressNotification(
                title = initialTitle,
                text = "Preparing transfer...",
                progress = 0,
                indeterminate = true,
                isUpload = initialIsUpload
            )
        )

        val job = serviceScope.launch {
            try {
                when (action) {
                    ACTION_UPLOAD_SINGLE_FILE -> handleSingleFileUpload(intent)
                    ACTION_UPLOAD_ZIP -> handleZipUpload(intent)
                    ACTION_IMPORT_REPO -> handleRepoImport(intent)
                    ACTION_DOWNLOAD_ARTIFACT -> handleArtifactDownload(intent)
                }
            } catch (_: CancellationException) {
                AppLogger.i("TransferService", "Foreground transfer cancelled by user.")
                TransferStateHolder.clearState()
            } catch (e: Exception) {
                AppLogger.e("TransferService", "Foreground transfer failed: ${e.message}", e)
                val type = when (action) {
                    ACTION_UPLOAD_SINGLE_FILE -> TransferType.UPLOAD_FILE
                    ACTION_UPLOAD_ZIP -> TransferType.UPLOAD_ZIP
                    ACTION_IMPORT_REPO -> TransferType.IMPORT_REPO
                    else -> TransferType.DOWNLOAD_ARTIFACT
                }
                val message = "Transfer failed: ${e.message}"
                TransferStateHolder.finishAndEmit(
                    TransferCompletionEvent(
                        type = type,
                        owner = intent.getStringExtra(EXTRA_OWNER).orEmpty(),
                        repoName = intent.getStringExtra(EXTRA_REPO_NAME).orEmpty(),
                        targetPath = intent.getStringExtra(EXTRA_TARGET_PATH).orEmpty(),
                        success = false,
                        message = message
                    )
                )
                showToast(message)
                showCompletionNotification("Transfer Failed", e.message ?: "Unknown error", isUpload = initialIsUpload)
            } finally {
                if (activeJob == coroutineContext[Job]) {
                    activeJob = null
                    stopSelfForeground()
                }
            }
        }
        activeJob = job

        return START_NOT_STICKY
    }

    private suspend fun handleSingleFileUpload(intent: Intent) {
        val owner = intent.getStringExtra(EXTRA_OWNER).orEmpty()
        val repoName = intent.getStringExtra(EXTRA_REPO_NAME).orEmpty()
        val branch = intent.getStringExtra(EXTRA_BRANCH).orEmpty().ifBlank { "main" }
        val targetPath = intent.getStringExtra(EXTRA_TARGET_PATH).orEmpty()
        val fileName = intent.getStringExtra(EXTRA_FILE_NAME).orEmpty().ifBlank { "uploaded_file" }
        val uriString = intent.getStringExtra(EXTRA_URI) ?: intent.data?.toString()
        val isDemo = intent.getBooleanExtra(EXTRA_IS_DEMO, false)

        if (uriString.isNullOrBlank()) {
            throw IllegalArgumentException("Missing file URI")
        }
        val fileUri = Uri.parse(uriString)
        val fullPath = if (targetPath.isBlank()) fileName else "$targetPath/$fileName"

        TransferStateHolder.startTransfer(
            type = TransferType.UPLOAD_FILE,
            title = "Uploading File",
            subtitle = "Uploading '$fileName' to /${targetPath.ifEmpty { "root" }}...",
            step = "Reading $fileName...",
            owner = owner,
            repoName = repoName,
            current = 0,
            total = 1,
            progress = 0.05f,
            isIndeterminate = false,
            canCancel = true
        )
        notifyProgressThrottled("Uploading File", "Reading $fileName...", 5, false, isUpload = true, force = true)

        val totalSize = queryFileSize(fileUri)
        val bytes = contentResolver.openInputStream(fileUri)?.use { rawInput ->
            BufferedInputStream(rawInput, STREAM_BUFFER_SIZE).use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(STREAM_BUFFER_SIZE)
                var bytesRead: Int
                var totalRead = 0L
                while (input.read(buffer).also { bytesRead = it } != -1) {
                    if (!currentCoroutineContext().isActive) throw CancellationException()
                    out.write(buffer, 0, bytesRead)
                    totalRead += bytesRead
                    if (totalSize > 0L) {
                        val ratio = (totalRead.toFloat() / totalSize).coerceIn(0f, 1f)
                        val progress = 0.05f + ratio * 0.40f
                        val text = "Reading $fileName (${formatBytes(totalRead)} / ${formatBytes(totalSize)})"
                        TransferStateHolder.updateProgress(text, progress, current = 0, total = 1)
                        notifyProgressThrottled("Uploading File", text, (progress * 100).toInt(), false, isUpload = true)
                    }
                }
                out.toByteArray()
            }
        } ?: throw IllegalStateException("Failed to open selected file.")

        if (!currentCoroutineContext().isActive) throw CancellationException()

        TransferStateHolder.updateProgress("Encoding $fileName...", 0.50f, current = 0, total = 1)
        notifyProgressThrottled("Uploading File", "Encoding $fileName...", 50, false, isUpload = true, force = true)

        val b64Content = Base64.encodeToString(bytes, Base64.NO_WRAP)

        if (isDemo) {
            delay(600)
            val newFile = FileItem(
                name = fileName,
                path = fullPath,
                type = "file",
                size = bytes.size.toLong(),
                content = String(bytes)
            )
            val msg = "File '$fileName' uploaded to /${targetPath.ifEmpty { "root" }} (Demo Mode)"
            TransferStateHolder.finishAndEmit(
                TransferCompletionEvent(
                    type = TransferType.UPLOAD_FILE,
                    owner = owner,
                    repoName = repoName,
                    targetPath = targetPath,
                    success = true,
                    message = msg,
                    addedFileItem = newFile
                )
            )
            showToast(msg)
            showCompletionNotification("Upload Complete", msg, isUpload = true)
            return
        }

        TransferStateHolder.updateProgress("Processing (1/1): $fullPath", 0.72f, current = 1, total = 1)
        notifyProgressThrottled("Uploading File", "Committing $fileName to GitHub...", 72, false, isUpload = true, force = true)

        val api = RetrofitClient.getService(tokenManager)
        val req = CreateFileRequest(
            message = "Upload $fileName to /${targetPath.ifEmpty { "root" }} via FastGit Mobile App",
            content = b64Content,
            branch = branch
        )
        api.createOrUpdateFile(owner, repoName, fullPath, req)

        val msg = "File '$fileName' uploaded successfully!"
        AppLogger.s("FileTree", "Uploaded file '$fullPath' to GitHub branch '$branch'")
        TransferStateHolder.finishAndEmit(
            TransferCompletionEvent(
                type = TransferType.UPLOAD_FILE,
                owner = owner,
                repoName = repoName,
                targetPath = targetPath,
                success = true,
                message = msg
            )
        )
        showToast(msg)
        showCompletionNotification("Upload Complete", msg, isUpload = true)
    }

    private suspend fun handleZipUpload(intent: Intent) {
        val owner = intent.getStringExtra(EXTRA_OWNER).orEmpty()
        val repoName = intent.getStringExtra(EXTRA_REPO_NAME).orEmpty()
        val branch = intent.getStringExtra(EXTRA_BRANCH).orEmpty().ifBlank { "main" }
        val uriString = intent.getStringExtra(EXTRA_URI) ?: intent.data?.toString()
        val isDemo = intent.getBooleanExtra(EXTRA_IS_DEMO, false)

        if (uriString.isNullOrBlank()) {
            throw IllegalArgumentException("Missing ZIP URI")
        }
        val zipUri = Uri.parse(uriString)
        val tempDir = File(cacheDir, "unzipped_project_${System.currentTimeMillis()}")

        TransferStateHolder.startTransfer(
            type = TransferType.UPLOAD_ZIP,
            title = "Uploading Android Project ZIP",
            subtitle = "Extracting, scanning, and preserving folder hierarchy on GitHub...",
            step = "Reading ZIP file...",
            owner = owner,
            repoName = repoName,
            current = 0,
            total = 0,
            progress = 0.05f,
            isIndeterminate = true,
            canCancel = true
        )
        notifyProgressThrottled("Uploading Project ZIP", "Reading ZIP file...", 5, true, isUpload = true, force = true)

        try {
            AppLogger.i("ZipUpload", "Starting foreground ZIP upload for URI: $zipUri")
            val inputStream = contentResolver.openInputStream(zipUri)
                ?: throw IllegalStateException("Failed to open InputStream for ZIP URI")

            TransferStateHolder.updateProgress("Extracting files...", 0.15f, isIndeterminate = true)
            notifyProgressThrottled("Uploading Project ZIP", "Extracting files...", 15, true, isUpload = true, force = true)

            val extractedFiles = inputStream.use { stream ->
                ZipUtils.unzip(stream, tempDir)
            }
            AppLogger.s("ZipUpload", "Unzipped ${extractedFiles.size} raw file objects to disk")

            TransferStateHolder.updateProgress("Scanning folder structure...", 0.25f, isIndeterminate = true)
            val scannedFiles = ZipUtils.scanDirectory(tempDir)
            AppLogger.i("ZipUpload", "Scanned ${scannedFiles.size} project files with relative paths")

            if (scannedFiles.isEmpty()) {
                val msg = "ZIP archive contains no valid project files"
                TransferStateHolder.finishAndEmit(
                    TransferCompletionEvent(
                        type = TransferType.UPLOAD_ZIP,
                        owner = owner,
                        repoName = repoName,
                        success = false,
                        message = msg
                    )
                )
                showToast(msg)
                return
            }

            val total = scannedFiles.size
            var uploadedCount = 0
            val api = if (!isDemo) RetrofitClient.getService(tokenManager) else null

            for (scanned in scannedFiles) {
                if (!currentCoroutineContext().isActive) throw CancellationException()

                uploadedCount++
                val progressRatio = 0.25f + (uploadedCount.toFloat() / total) * 0.70f
                val stepText = scanned.relativePath
                TransferStateHolder.updateProgress(
                    step = stepText,
                    progress = progressRatio,
                    current = uploadedCount,
                    total = total,
                    isIndeterminate = false
                )
                notifyProgressThrottled(
                    title = "Uploading Project ZIP ($uploadedCount/$total)",
                    text = stepText,
                    progress = (progressRatio * 100).toInt(),
                    indeterminate = false,
                    isUpload = true
                )

                if (api != null) {
                    try {
                        AppLogger.i("GitHubAPI", "Uploading file $uploadedCount/$total to GitHub: ${scanned.relativePath}")
                        val req = CreateFileRequest(
                            message = "Add ${scanned.relativePath} via FastGit Mobile App",
                            content = scanned.contentBase64,
                            branch = branch
                        )
                        api.createOrUpdateFile(owner, repoName, scanned.relativePath, req)
                        AppLogger.s("GitHubAPI", "Committed ${scanned.relativePath} to GitHub!")
                    } catch (e: Exception) {
                        AppLogger.e("GitHubAPI", "Failed to commit file ${scanned.relativePath}: ${e.message}", e)
                    }
                } else {
                    delay(40)
                }
            }

            val newlyExtractedTree = buildFileTreeFromScannedFiles(scannedFiles)
            val msg = "Project ZIP uploaded successfully! ($total files extracted)"
            AppLogger.s("ZipUpload", msg)

            TransferStateHolder.finishAndEmit(
                TransferCompletionEvent(
                    type = TransferType.UPLOAD_ZIP,
                    owner = owner,
                    repoName = repoName,
                    success = true,
                    message = msg,
                    newlyExtractedTree = newlyExtractedTree
                )
            )
            showToast(msg)
            showCompletionNotification("ZIP Upload Complete", msg, isUpload = true)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private suspend fun handleRepoImport(intent: Intent) {
        val sourceOwner = intent.getStringExtra(EXTRA_SOURCE_OWNER).orEmpty()
        val sourceRepo = intent.getStringExtra(EXTRA_SOURCE_REPO).orEmpty()
        val targetRepoName = intent.getStringExtra(EXTRA_REPO_NAME).orEmpty()
        val isPrivate = intent.getBooleanExtra(EXTRA_IS_PRIVATE, false)
        val isDemo = intent.getBooleanExtra(EXTRA_IS_DEMO, false)
        val cleanUrl = "https://github.com/$sourceOwner/$sourceRepo"

        TransferStateHolder.startTransfer(
            type = TransferType.IMPORT_REPO,
            title = "Importing Repository Files",
            subtitle = "Downloading archive, extracting files, and committing to new repository...",
            step = "Initializing repository import...",
            owner = sourceOwner,
            repoName = targetRepoName,
            current = 0,
            total = 0,
            progress = 0f,
            isIndeterminate = true,
            canCancel = true
        )
        notifyProgressThrottled("Importing Repository Files", "Initializing repository import...", 0, true, isUpload = true, force = true)

        if (isDemo) {
            delay(1000)
            val imported = Repository(
                id = System.currentTimeMillis(),
                name = targetRepoName,
                fullName = "developer_android/$targetRepoName",
                owner = User(login = "developer_android"),
                description = "Imported repository from $cleanUrl",
                private = isPrivate,
                defaultBranch = "main",
                stargazersCount = 0,
                language = "Kotlin",
                updatedAt = "Just now"
            )
            val msg = "Repository '$targetRepoName' imported successfully!"
            TransferStateHolder.finishAndEmit(
                TransferCompletionEvent(
                    type = TransferType.IMPORT_REPO,
                    owner = "developer_android",
                    repoName = targetRepoName,
                    success = true,
                    message = msg,
                    addedRepository = imported
                )
            )
            showToast(msg)
            showCompletionNotification("Import Complete", msg, isUpload = true)
            return
        }

        val api = RetrofitClient.getService(tokenManager)
        val currentUser = try { api.getCurrentUser() } catch (_: Exception) { null }
        val newOwner = currentUser?.login ?: "developer"

        TransferStateHolder.updateProgress("Creating repository '$targetRepoName'...", 0f, isIndeterminate = true)
        notifyProgressThrottled("Importing Repository Files", "Creating repository '$targetRepoName'...", 0, true, isUpload = true, force = true)

        val createReq = CreateRepoRequest(
            name = targetRepoName,
            description = "Imported copy from $cleanUrl",
            private = isPrivate,
            autoInit = false
        )
        val newRepo = api.createRepository(createReq)
        val actualNewOwner = newRepo.owner?.login?.ifBlank { null } ?: newOwner
        AppLogger.s("RepositoryViewModel", "Created target repository '${newRepo.fullName}' on GitHub.")

        var filesImportedCount = 0
        val tempZip = File.createTempFile("import_source_", ".zip", cacheDir)
        val tempDir = File(cacheDir, "import_extract_${System.currentTimeMillis()}").apply { mkdirs() }

        try {
            TransferStateHolder.updateProgress("Downloading source archive ($sourceOwner/$sourceRepo)...", 0f, isIndeterminate = true)
            notifyProgressThrottled("Importing Repository Files", "Downloading source archive...", 0, true, isUpload = true, force = true)

            val sourceBranch = try {
                api.getRepository(sourceOwner, sourceRepo).defaultBranch.ifBlank { "main" }
            } catch (_: Exception) {
                "main"
            }

            val zipUrl = "https://api.github.com/repos/$sourceOwner/$sourceRepo/zipball/$sourceBranch"
            val request = Request.Builder()
                .url(zipUrl)
                .header("Accept", "application/vnd.github.v3+json")
                .build()

            val downloaded = RetrofitClient.getDownloadClient(tokenManager).newCall(request).execute().use { response ->
                val body = response.body
                if (response.isSuccessful && body != null) {
                    BufferedInputStream(body.byteStream(), STREAM_BUFFER_SIZE).use { input ->
                        BufferedOutputStream(FileOutputStream(tempZip), STREAM_BUFFER_SIZE).use { output ->
                            val buffer = ByteArray(STREAM_BUFFER_SIZE)
                            var bytesRead: Int
                            while (input.read(buffer).also { bytesRead = it } != -1) {
                                if (!currentCoroutineContext().isActive) throw CancellationException()
                                output.write(buffer, 0, bytesRead)
                            }
                            output.flush()
                        }
                    }
                    true
                } else {
                    false
                }
            }

            if (downloaded) {
                TransferStateHolder.updateProgress("Extracting files...", 0f, isIndeterminate = true)
                FileInputStream(tempZip).use { ZipUtils.unzip(it, tempDir) }
                val scannedFiles = ZipUtils.scanDirectory(tempDir)
                val totalFiles = scannedFiles.size
                AppLogger.i("RepositoryViewModel", "Scanned $totalFiles files from source repository.")

                for ((index, scanned) in scannedFiles.withIndex()) {
                    if (!currentCoroutineContext().isActive) throw CancellationException()

                    val currentNum = index + 1
                    val progressRatio = if (totalFiles > 0) currentNum.toFloat() / totalFiles else 0f
                    TransferStateHolder.updateProgress(
                        step = scanned.relativePath,
                        progress = progressRatio,
                        current = currentNum,
                        total = totalFiles,
                        isIndeterminate = false
                    )
                    notifyProgressThrottled(
                        title = "Importing $targetRepoName ($currentNum/$totalFiles)",
                        text = scanned.relativePath,
                        progress = (progressRatio * 100).toInt(),
                        indeterminate = false,
                        isUpload = true
                    )

                    try {
                        val req = CreateFileRequest(
                            message = "Import ${scanned.relativePath} from $sourceOwner/$sourceRepo",
                            content = scanned.contentBase64,
                            branch = newRepo.defaultBranch
                        )
                        api.createOrUpdateFile(actualNewOwner, targetRepoName, scanned.relativePath, req)
                        filesImportedCount++
                    } catch (e: Exception) {
                        AppLogger.e("RepositoryViewModel", "Failed to transfer file ${scanned.relativePath}: ${e.message}")
                    }
                }
            }
        } finally {
            tempZip.delete()
            tempDir.deleteRecursively()
        }

        val msg = "Repository '$targetRepoName' created and imported successfully! ($filesImportedCount files copied)"
        TransferStateHolder.finishAndEmit(
            TransferCompletionEvent(
                type = TransferType.IMPORT_REPO,
                owner = actualNewOwner,
                repoName = targetRepoName,
                success = true,
                message = msg,
                addedRepository = newRepo
            )
        )
        showToast(msg)
        showCompletionNotification("Import Complete", msg, isUpload = true)
    }

    private suspend fun handleArtifactDownload(intent: Intent) {
        val owner = intent.getStringExtra(EXTRA_OWNER).orEmpty()
        val repoName = intent.getStringExtra(EXTRA_REPO_NAME).orEmpty()
        val runId = intent.getLongExtra(EXTRA_RUN_ID, -1L)
        val isDemo = intent.getBooleanExtra(EXTRA_IS_DEMO, false)

        TransferStateHolder.startTransfer(
            type = TransferType.DOWNLOAD_ARTIFACT,
            title = "Downloading Artifacts",
            subtitle = "Downloading and extracting build APK artifacts to Downloads/FastGit/Artifacts...",
            step = "Fetching build artifacts...",
            owner = owner,
            repoName = repoName,
            current = 0,
            total = 0,
            progress = 0.03f,
            isIndeterminate = true,
            canCancel = true
        )
        notifyProgressThrottled("Downloading Artifacts", "Fetching build artifacts...", 3, true, isUpload = false, force = true)

        if (isDemo) {
            delay(600)
            TransferStateHolder.updateProgress("Downloading artifact: Hfm-Release-Demo.apk...", 0.45f, current = 1, total = 1)
            delay(600)
            TransferStateHolder.updateProgress("Extracting APK artifact files...", 0.80f, current = 1, total = 1)
            delay(400)
            val mockApkBytes = "Mock Release APK Content".toByteArray()
            val savedFile = DownloadUtils.saveBinaryToDownloads(applicationContext, "Artifacts", "Hfm-Release-Demo.apk", mockApkBytes)
            val msg = if (savedFile != null) {
                "Demo APK saved to Downloads/FastGit/Artifacts/Hfm-Release-Demo.apk"
            } else {
                "Failed to save Demo APK to local storage"
            }
            TransferStateHolder.finishAndEmit(
                TransferCompletionEvent(
                    type = TransferType.DOWNLOAD_ARTIFACT,
                    owner = owner,
                    repoName = repoName,
                    success = savedFile != null,
                    message = msg
                )
            )
            showToast(msg)
            showCompletionNotification("Artifact Downloaded", msg, isUpload = false)
            return
        }

        val api = RetrofitClient.getService(tokenManager)
        val response = api.getWorkflowRunArtifacts(owner, repoName, runId)
        val artifacts = response.artifacts.filter { !it.expired }

        if (artifacts.isEmpty()) {
            val msg = "No active build artifacts found for this run."
            TransferStateHolder.finishAndEmit(
                TransferCompletionEvent(
                    type = TransferType.DOWNLOAD_ARTIFACT,
                    owner = owner,
                    repoName = repoName,
                    success = false,
                    message = msg
                )
            )
            showToast(msg)
            return
        }

        val totalArtifacts = artifacts.size
        var completedCount = 0
        val downloadClient = RetrofitClient.getDownloadClient(tokenManager)

        for (artifact in artifacts) {
            if (!currentCoroutineContext().isActive) throw CancellationException()

            completedCount++
            val tempZipFile = File(cacheDir, "artifact_${artifact.id}.zip")
            try {
                val baseStart = (completedCount - 1).toFloat() / totalArtifacts
                val span = 1f / totalArtifacts

                val request = Request.Builder()
                    .url("https://api.github.com/repos/$owner/$repoName/actions/artifacts/${artifact.id}/zip")
                    .header("Accept", "application/vnd.github.v3+json")
                    .build()

                downloadClient.newCall(request).execute().use { dlResponse ->
                    val body = dlResponse.body
                    if (!dlResponse.isSuccessful || body == null) {
                        throw IllegalStateException("Failed to download '${artifact.name}': HTTP ${dlResponse.code} ${dlResponse.message}")
                    }

                    val contentLength = if (body.contentLength() > 0L) body.contentLength() else artifact.sizeInBytes
                    val buffer = ByteArray(STREAM_BUFFER_SIZE)
                    var bytesRead: Int
                    var totalBytesRead = 0L
                    var lastUiUpdateMs = 0L

                    BufferedInputStream(body.byteStream(), STREAM_BUFFER_SIZE).use { input ->
                        BufferedOutputStream(FileOutputStream(tempZipFile), STREAM_BUFFER_SIZE).use { output ->
                            while (input.read(buffer).also { bytesRead = it } != -1) {
                                if (!currentCoroutineContext().isActive) throw CancellationException()
                                output.write(buffer, 0, bytesRead)
                                totalBytesRead += bytesRead

                                val now = System.currentTimeMillis()
                                if (now - lastUiUpdateMs >= 150L) {
                                    lastUiUpdateMs = now
                                    if (contentLength > 0L) {
                                        val dlRatio = (totalBytesRead.toFloat() / contentLength).coerceIn(0f, 1f)
                                        val overall = baseStart + span * (dlRatio * 0.80f)
                                        val stepText = "${artifact.name} (${formatBytes(totalBytesRead)} / ${formatBytes(contentLength)})"
                                        TransferStateHolder.updateProgress(
                                            step = stepText,
                                            progress = overall,
                                            current = completedCount,
                                            total = totalArtifacts,
                                            isIndeterminate = false
                                        )
                                        notifyProgressThrottled(
                                            title = "Downloading Artifact ($completedCount/$totalArtifacts)",
                                            text = stepText,
                                            progress = (overall * 100).toInt(),
                                            indeterminate = false,
                                            isUpload = false
                                        )
                                    } else {
                                        val stepText = "${artifact.name} (${formatBytes(totalBytesRead)})"
                                        TransferStateHolder.updateProgress(
                                            step = stepText,
                                            progress = baseStart + span * 0.40f,
                                            current = completedCount,
                                            total = totalArtifacts,
                                            isIndeterminate = true
                                        )
                                        notifyProgressThrottled(
                                            title = "Downloading Artifact ($completedCount/$totalArtifacts)",
                                            text = stepText,
                                            progress = 0,
                                            indeterminate = true,
                                            isUpload = false
                                        )
                                    }
                                }
                            }
                            output.flush()
                        }
                    }
                }

                // Stream ZIP extraction straight to Downloads/FastGit/Artifacts without loading entire APK into RAM
                val extractProgress = baseStart + span * 0.88f
                TransferStateHolder.updateProgress(
                    step = "Extracting ${artifact.name}...",
                    progress = extractProgress,
                    current = completedCount,
                    total = totalArtifacts,
                    isIndeterminate = false
                )
                notifyProgressThrottled(
                    title = "Extracting Artifact ($completedCount/$totalArtifacts)",
                    text = artifact.name,
                    progress = (extractProgress * 100).toInt(),
                    indeterminate = false,
                    isUpload = false,
                    force = true
                )

                extractArtifactStreamToDownloads(tempZipFile)
                AppLogger.s("Artifacts", "Downloaded & extracted artifact '${artifact.name}' cleanly.")
            } finally {
                tempZipFile.delete()
            }
        }

        val msg = if (totalArtifacts == 1) {
            "Downloaded '${artifacts.first().name}' to Downloads/FastGit/Artifacts"
        } else {
            "Downloaded & extracted $totalArtifacts artifacts to Downloads/FastGit/Artifacts"
        }

        TransferStateHolder.finishAndEmit(
            TransferCompletionEvent(
                type = TransferType.DOWNLOAD_ARTIFACT,
                owner = owner,
                repoName = repoName,
                success = true,
                message = msg
            )
        )
        showToast(msg)
        showCompletionNotification("Artifact Download Complete", msg, isUpload = false)
    }

    private suspend fun extractArtifactStreamToDownloads(zipFile: File) {
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        BufferedInputStream(FileInputStream(zipFile), STREAM_BUFFER_SIZE).use { fis ->
            ZipInputStream(fis).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!currentCoroutineContext().isActive) throw CancellationException()
                    if (!entry.isDirectory) {
                        val safeName = File(entry.name).name
                        if (safeName.isNotBlank() && !safeName.startsWith("._") && safeName != ".DS_Store") {
                            saveStreamToArtifactsDownloads(safeName, zis, buffer)
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
    }

    private fun saveStreamToArtifactsDownloads(
        fileName: String,
        zipInputStream: ZipInputStream,
        buffer: ByteArray
    ) {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mimeType = when (ext) {
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            "aab" -> "application/octet-stream"
            "txt", "log" -> "text/plain"
            else -> "application/octet-stream"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = applicationContext.contentResolver
            val contentValues = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/FastGit/Artifacts")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
                ?: throw IllegalStateException("MediaStore failed to allocate URI for $fileName")
            try {
                resolver.openOutputStream(uri)?.use { rawOut ->
                    BufferedOutputStream(rawOut, STREAM_BUFFER_SIZE).use { out ->
                        var bytesRead: Int
                        while (zipInputStream.read(buffer).also { bytesRead = it } != -1) {
                            out.write(buffer, 0, bytesRead)
                        }
                        out.flush()
                    }
                }
                val doneValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val artifactsDir = File(downloadsDir, "FastGit/Artifacts")
            if (!artifactsDir.exists()) artifactsDir.mkdirs()
            val outFile = File(artifactsDir, fileName)
            BufferedOutputStream(FileOutputStream(outFile), STREAM_BUFFER_SIZE).use { out ->
                var bytesRead: Int
                while (zipInputStream.read(buffer).also { bytesRead = it } != -1) {
                    out.write(buffer, 0, bytesRead)
                }
                out.flush()
            }
        }
    }

    private fun queryFileSize(uri: Uri): Long {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx != -1 && cursor.moveToFirst() && !cursor.isNull(idx)) cursor.getLong(idx) else -1L
            } ?: -1L
        } catch (_: Exception) {
            -1L
        }
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) {
            String.format(Locale.US, "%.1f MB", mb)
        } else {
            String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shows progress for FastGit background uploads, imports, and downloads"
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun enterForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopSelfForeground() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notifyProgressThrottled(
        title: String,
        text: String,
        progress: Int,
        indeterminate: Boolean,
        isUpload: Boolean,
        force: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotifyTimeMs < 250L && progress == lastNotifyPercent) {
            return
        }
        lastNotifyTimeMs = now
        lastNotifyPercent = progress
        notificationManager.notify(
            NOTIFICATION_ID,
            buildProgressNotification(title, text, progress, indeterminate, isUpload)
        )
    }

    private fun buildProgressNotification(
        title: String,
        text: String,
        progress: Int,
        indeterminate: Boolean,
        isUpload: Boolean
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(this, TransferForegroundService::class.java).apply {
            action = ACTION_CANCEL
        }
        val cancelPendingIntent = PendingIntent.getService(
            this,
            1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val icon = if (isUpload) android.R.drawable.stat_sys_upload else android.R.drawable.stat_sys_download

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress.coerceIn(0, 100), indeterminate)
            .setContentIntent(openPendingIntent)
            .addAction(0, "Cancel", cancelPendingIntent)
            .build()
    }

    private fun showCompletionNotification(title: String, text: String, isUpload: Boolean) {
        val icon = if (isUpload) android.R.drawable.stat_sys_upload_done else android.R.drawable.stat_sys_download_done
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        notificationManager.notify(COMPLETION_NOTIFICATION_ID, notification)
    }

    private fun showToast(message: String) {
        mainHandler.post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }
}