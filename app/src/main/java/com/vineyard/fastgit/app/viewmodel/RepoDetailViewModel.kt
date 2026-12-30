package com.vineyard.fastgit.app.viewmodel

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vineyard.fastgit.app.models.*
import com.vineyard.fastgit.app.network.GitHubApiService
import com.vineyard.fastgit.app.network.RetrofitClient
import com.vineyard.fastgit.app.services.TransferForegroundService
import com.vineyard.fastgit.app.utils.AppLogger
import com.vineyard.fastgit.app.utils.DownloadUtils
import com.vineyard.fastgit.app.utils.TokenManager
import com.vineyard.fastgit.app.utils.TransferStateHolder
import com.vineyard.fastgit.app.utils.TransferType
import com.vineyard.fastgit.app.utils.ZipUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import okhttp3.Request
import okhttp3.ResponseBody

enum class MediaFileType {
    IMAGE,
    VIDEO
}

data class ActiveMediaFile(
    val fileItem: FileItem,
    val mediaType: MediaFileType,
    val streamUrl: String,
    val authToken: String? = null
)

class RepoDetailViewModel(
    application: Application,
    val owner: String,
    val repoName: String
) : AndroidViewModel(application) {

    private val tokenManager = TokenManager(application)
    private var pollingJob: Job? = null
    private var deleteJob: Job? = null

    // Repository state
    private val _repository = MutableStateFlow<Repository?>(null)
    val repository: StateFlow<Repository?> = _repository

    // File Tree Explorer
    private val _treeItems = MutableStateFlow<List<FileItem>>(emptyList())
    val treeItems: StateFlow<List<FileItem>> = _treeItems

    private val _currentPath = MutableStateFlow("")
    val currentPath: StateFlow<String> = _currentPath

    // Active File Editor
    private val _activeFile = MutableStateFlow<FileItem?>(null)
    val activeFile: StateFlow<FileItem?> = _activeFile

    private val _fileContent = MutableStateFlow("")
    val fileContent: StateFlow<String> = _fileContent

    // Active Media Viewer (Image / Video)
    private val _activeMediaFile = MutableStateFlow<ActiveMediaFile?>(null)
    val activeMediaFile: StateFlow<ActiveMediaFile?> = _activeMediaFile

    // Branches
    private val _branches = MutableStateFlow<List<Branch>>(emptyList())
    val branches: StateFlow<List<Branch>> = _branches

    private val _currentBranch = MutableStateFlow("main")
    val currentBranch: StateFlow<String> = _currentBranch

    // Commits
    private val _commits = MutableStateFlow<List<Commit>>(emptyList())
    val commits: StateFlow<List<Commit>> = _commits

    // Pull Requests
    private val _pullRequests = MutableStateFlow<List<PullRequest>>(emptyList())
    val pullRequests: StateFlow<List<PullRequest>> = _pullRequests

    // Issues
    private val _issues = MutableStateFlow<List<Issue>>(emptyList())
    val issues: StateFlow<List<Issue>> = _issues

    // Actions & Workflows
    private val _workflows = MutableStateFlow<List<Workflow>>(emptyList())
    val workflows: StateFlow<List<Workflow>> = _workflows

    private val _workflowRuns = MutableStateFlow<List<WorkflowRun>>(emptyList())
    val workflowRuns: StateFlow<List<WorkflowRun>> = _workflowRuns

    // Workflow Logs State
    private val _workflowLogs = MutableStateFlow<String?>(null)
    val workflowLogs: StateFlow<String?> = _workflowLogs

    private val _isLogsLoading = MutableStateFlow(false)
    val isLogsLoading: StateFlow<Boolean> = _isLogsLoading

    // Releases
    private val _releases = MutableStateFlow<List<Release>>(emptyList())
    val releases: StateFlow<List<Release>> = _releases

    // Progress State for Uploading Project ZIP
    private val _isUploadingZip = MutableStateFlow(false)
    val isUploadingZip: StateFlow<Boolean> = _isUploadingZip

    private val _uploadStep = MutableStateFlow("")
    val uploadStep: StateFlow<String> = _uploadStep

    private val _uploadProgress = MutableStateFlow(0f)
    val uploadProgress: StateFlow<Float> = _uploadProgress

    // Progress State for Visual File/Folder Deletion
    private val _isDeletingFiles = MutableStateFlow(false)
    val isDeletingFiles: StateFlow<Boolean> = _isDeletingFiles

    private val _deleteStep = MutableStateFlow("")
    val deleteStep: StateFlow<String> = _deleteStep

    private val _deleteProgress = MutableStateFlow(0f)
    val deleteProgress: StateFlow<Float> = _deleteProgress

    // Progress State for Smart Refactoring
    private val _isRefactoring = MutableStateFlow(false)
    val isRefactoring: StateFlow<Boolean> = _isRefactoring

    private val _refactorStep = MutableStateFlow("")
    val refactorStep: StateFlow<String> = _refactorStep

    private val _refactorProgress = MutableStateFlow(0f)
    val refactorProgress: StateFlow<Float> = _refactorProgress

    // Progress State for Downloading Build Artifacts
    private val _isDownloadingArtifact = MutableStateFlow(false)
    val isDownloadingArtifact: StateFlow<Boolean> = _isDownloadingArtifact

    private val _artifactDownloadStep = MutableStateFlow("")
    val artifactDownloadStep: StateFlow<String> = _artifactDownloadStep

    private val _artifactDownloadProgress = MutableStateFlow<Float?>(0f)
    val artifactDownloadProgress: StateFlow<Float?> = _artifactDownloadProgress

    // Status / Messages
    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    init {
        AppLogger.i("RepoDetail", "Initializing RepoDetailViewModel for $owner/$repoName")
        loadRepositoryDetails()
        observeTransferCompletions()
    }

    private fun observeTransferCompletions() {
        viewModelScope.launch {
            TransferStateHolder.completionEvents.collect { event ->
                if (!event.owner.equals(owner, ignoreCase = true) ||
                    !event.repoName.equals(repoName, ignoreCase = true)
                ) {
                    return@collect
                }

                _statusMessage.value = event.message

                if (event.success) {
                    when (event.type) {
                        TransferType.UPLOAD_ZIP -> {
                            if (event.newlyExtractedTree != null) {
                                _treeItems.value = event.newlyExtractedTree
                            } else {
                                loadContents(_currentPath.value)
                            }
                        }
                        TransferType.UPLOAD_FILE -> {
                            if (tokenManager.isDemoMode() && event.addedFileItem != null) {
                                _treeItems.value = _treeItems.value + event.addedFileItem
                            } else {
                                loadContents(_currentPath.value)
                            }
                        }
                        else -> Unit
                    }
                }
            }
        }
    }

    private fun detectMediaType(fileName: String): MediaFileType? {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "heic", "heif" -> MediaFileType.IMAGE
            "mp4", "mov", "mkv", "webm", "avi", "3gp", "m4v", "flv" -> MediaFileType.VIDEO
            else -> null
        }
    }

    private fun mergePaths(currentPath: String, fileName: String): String {
        if (currentPath.isBlank()) return fileName
        val cleanCurrent = currentPath.trim('/').replace('\\', '/')
        val cleanFile = fileName.trim('/').replace('\\', '/')

        val currentSegments = cleanCurrent.split('/')
        val fileSegments = cleanFile.split('/')

        var overlapCount = 0
        val maxPossibleOverlap = minOf(currentSegments.size, fileSegments.size)

        for (i in 1..maxPossibleOverlap) {
            val subCurrent = currentSegments.takeLast(i)
            val subFile = fileSegments.take(i)
            if (subCurrent == subFile) {
                overlapCount = i
            }
        }

        return if (overlapCount > 0) {
            val mergedSegments = currentSegments + fileSegments.drop(overlapCount)
            mergedSegments.joinToString("/")
        } else {
            "$cleanCurrent/$cleanFile"
        }
    }

    fun loadRepositoryDetails() {
        viewModelScope.launch {
            _isLoading.value = true
            AppLogger.i("RepoDetail", "Loading repository details for $owner/$repoName (DemoMode=${tokenManager.isDemoMode()})")
            try {
                if (tokenManager.isDemoMode()) {
                    _repository.value = Repository(
                        id = 1001,
                        name = repoName,
                        fullName = "$owner/$repoName",
                        owner = User(login = owner),
                        description = "Android GitHub Workspace client sample project",
                        defaultBranch = "main",
                        stargazersCount = 89,
                        forksCount = 24,
                        language = "Kotlin"
                    )
                    _branches.value = listOf(Branch("main"), Branch("feature/ui-updates"), Branch("dev"))
                    _treeItems.value = getSampleAndroidProjectTree()
                    _commits.value = getSampleCommits()
                    _pullRequests.value = getSamplePullRequests()
                    _issues.value = getSampleIssues()
                    _workflows.value = listOf(Workflow(1, "Build Android APK", ".github/workflows/android.yml", "active"))
                    _workflowRuns.value = listOf(
                        WorkflowRun(
                            id = 101,
                            name = "Build Android APK",
                            status = "completed",
                            conclusion = "success",
                            displayTitle = "Update CodeEditorScreen.kt",
                            headBranch = "main",
                            runNumber = 79
                        ),
                        WorkflowRun(
                            id = 102,
                            name = "Build Android APK",
                            status = "completed",
                            conclusion = "success",
                            displayTitle = "Update SyntaxHighlighter.kt",
                            headBranch = "main",
                            runNumber = 78
                        ),
                        WorkflowRun(
                            id = 103,
                            name = "Build Android APK",
                            status = "completed",
                            conclusion = "success",
                            displayTitle = "Update CodeEditorScreen.kt",
                            headBranch = "main",
                            runNumber = 77
                        ),
                        WorkflowRun(
                            id = 104,
                            name = "Build Android APK",
                            status = "completed",
                            conclusion = "success",
                            displayTitle = "Update RepoDetailViewModel.kt",
                            headBranch = "main",
                            runNumber = 76
                        )
                    )
                    _releases.value = listOf(Release(1, "v1.0.0", "FastGit Initial Release", "Initial Android App release"))
                    AppLogger.s("RepoDetail", "Loaded repository details successfully in Demo Mode")
                } else {
                    val api = RetrofitClient.getService(tokenManager)
                    val repo = api.getRepository(owner, repoName)
                    _repository.value = repo
                    _currentBranch.value = repo.defaultBranch

                    val branchList = try { api.getBranches(owner, repoName) } catch (e: Exception) { listOf(Branch(repo.defaultBranch)) }
                    _branches.value = branchList

                    loadContents("")
                    loadCommits()
                    loadPullRequests()
                    loadIssues()
                    loadWorkflows()
                    loadReleases()
                    AppLogger.s("RepoDetail", "Fetched live repository details from GitHub API")
                }
            } catch (e: Exception) {
                AppLogger.e("RepoDetail", "Failed to load repository details: ${e.message}", e)
                _repository.value = Repository(name = repoName, fullName = "$owner/$repoName")
                _treeItems.value = getSampleAndroidProjectTree()
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun loadContents(path: String) {
        navigateToDirectory(path)
    }

    fun refreshExplorer() {
        loadContents(_currentPath.value)
    }

    fun refreshWorkflows() {
        loadWorkflows()
    }

    fun navigateToDirectory(path: String) {
        _currentPath.value = path
        if (tokenManager.isDemoMode()) {
            val root = getSampleAndroidProjectTree()
            _treeItems.value = root
            return
        }
        viewModelScope.launch {
            _isLoading.value = true
            try {
                AppLogger.i("GitHubAPI", "Fetching contents for path '$path' on branch '${_currentBranch.value}'")
                val api = RetrofitClient.getService(tokenManager)
                val contents = try {
                    api.getContents(owner, repoName, path, _currentBranch.value)
                } catch (e: retrofit2.HttpException) {
                    if (e.code() == 404) {
                        AppLogger.i("GitHubAPI", "Path '$path' returned 404 (empty repo or directory)")
                        emptyList()
                    } else {
                        throw e
                    }
                }

                if (path.isEmpty()) {
                    _treeItems.value = contents
                } else {
                    val currentTree = _treeItems.value
                    if (currentTree.isEmpty()) {
                        _treeItems.value = contents
                    } else {
                        val updated = updateTreeWithContents(currentTree, path, contents)
                        _treeItems.value = updated
                    }
                }
                AppLogger.s("GitHubAPI", "Successfully loaded ${contents.size} items for path '$path'")
            } catch (e: Exception) {
                AppLogger.e("GitHubAPI", "Error loading contents for path '$path': ${e.message}", e)
                if (path.isEmpty()) {
                    _treeItems.value = emptyList()
                } else {
                    _statusMessage.value = "Error loading directory '$path': ${e.message}"
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun fetchSubfolderContents(dirPath: String) {
        if (tokenManager.isDemoMode()) return
        viewModelScope.launch {
            try {
                AppLogger.i("GitHubAPI", "Fetching subfolder contents for '$dirPath'")
                val api = RetrofitClient.getService(tokenManager)
                val contents = api.getContents(owner, repoName, dirPath, _currentBranch.value)
                val updated = updateTreeWithContents(_treeItems.value, dirPath, contents)
                _treeItems.value = updated
                AppLogger.s("GitHubAPI", "Populated ${contents.size} children for subfolder '$dirPath'")
            } catch (e: Exception) {
                AppLogger.e("GitHubAPI", "Error fetching subfolder '$dirPath': ${e.message}", e)
            }
        }
    }

    private fun updateTreeWithContents(
        currentTree: List<FileItem>,
        targetPath: String,
        contents: List<FileItem>
    ): List<FileItem> {
        if (targetPath.isEmpty()) return contents

        val segments = targetPath.split("/").filter { it.isNotEmpty() }
        return updateTreeSegmentsRecursively(currentTree, segments, 0, contents)
    }

    private fun updateTreeSegmentsRecursively(
        nodes: List<FileItem>,
        segments: List<String>,
        segmentIndex: Int,
        newChildren: List<FileItem>
    ): List<FileItem> {
        if (segmentIndex >= segments.size) return nodes

        val currentSegmentName = segments[segmentIndex]
        val currentSegmentPath = segments.take(segmentIndex + 1).joinToString("/")

        val existingNodeIndex = nodes.indexOfFirst { it.name == currentSegmentName && it.type == "dir" }
        val mutableNodes = nodes.toMutableList()

        if (existingNodeIndex != -1) {
            val existingNode = mutableNodes[existingNodeIndex]
            if (segmentIndex == segments.size - 1) {
                mutableNodes[existingNodeIndex] = existingNode.copy(children = newChildren.toMutableList())
            } else {
                val updatedChildren = updateTreeSegmentsRecursively(
                    existingNode.children,
                    segments,
                    segmentIndex + 1,
                    newChildren
                )
                mutableNodes[existingNodeIndex] = existingNode.copy(children = updatedChildren.toMutableList())
            }
        } else {
            val isFinalSegment = segmentIndex == segments.size - 1
            val createdNode = FileItem(
                name = currentSegmentName,
                path = currentSegmentPath,
                type = "dir",
                children = if (isFinalSegment) newChildren.toMutableList() else mutableListOf()
            )

            if (!isFinalSegment) {
                val populatedChildren = updateTreeSegmentsRecursively(
                    createdNode.children,
                    segments,
                    segmentIndex + 1,
                    newChildren
                )
                mutableNodes.add(createdNode.copy(children = populatedChildren.toMutableList()))
            } else {
                mutableNodes.add(createdNode)
            }
        }

        return mutableNodes
    }

    fun openFile(fileItem: FileItem) {
        val mediaType = detectMediaType(fileItem.name)
        if (mediaType != null) {
            AppLogger.i("MediaViewer", "Opening media file '${fileItem.path}' as $mediaType")
            _isLoading.value = true
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    if (tokenManager.isDemoMode()) {
                        withContext(Dispatchers.Main) {
                            _activeMediaFile.value = ActiveMediaFile(
                                fileItem = fileItem,
                                mediaType = mediaType,
                                streamUrl = fileItem.downloadUrl ?: "",
                                authToken = null
                            )
                            _isLoading.value = false
                        }
                    } else {
                        var streamUrl = fileItem.downloadUrl
                        var updatedFileItem = fileItem

                        if (streamUrl.isNullOrBlank()) {
                            val api = RetrofitClient.getService(tokenManager)
                            val details = api.getSingleFileContent(owner, repoName, fileItem.path, _currentBranch.value)
                            streamUrl = details.downloadUrl
                            updatedFileItem = fileItem.copy(sha = details.sha ?: fileItem.sha)
                        }

                        if (streamUrl.isNullOrBlank()) {
                            val encodedBranch = Uri.encode(_currentBranch.value)
                            val encodedPath = fileItem.path.split("/").joinToString("/") { Uri.encode(it) }
                            streamUrl = "https://raw.githubusercontent.com/$owner/$repoName/$encodedBranch/$encodedPath"
                        }

                        val authToken = if (streamUrl.contains("token=", ignoreCase = true)) {
                            null
                        } else {
                            tokenManager.getToken()
                        }

                        withContext(Dispatchers.Main) {
                            _activeMediaFile.value = ActiveMediaFile(
                                fileItem = updatedFileItem,
                                mediaType = mediaType,
                                streamUrl = streamUrl,
                                authToken = authToken
                            )
                            _isLoading.value = false
                            AppLogger.s("MediaViewer", "Ready to display/stream ${fileItem.path}")
                        }
                    }
                } catch (e: Exception) {
                    AppLogger.e("MediaViewer", "Failed to prepare media file ${fileItem.path}: ${e.message}", e)
                    withContext(Dispatchers.Main) {
                        _statusMessage.value = "Failed to open media file: ${e.message}"
                        _isLoading.value = false
                    }
                }
            }
            return
        }

        AppLogger.i("CodeEditor", "Opening file '${fileItem.path}'")
        _isLoading.value = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (tokenManager.isDemoMode()) {
                    val className = fileItem.name.removeSuffix(".kt")
                    val content = fileItem.content ?: "// Sample Code Content for ${fileItem.name}\npackage com.vineyard.fastgit.app\n\nclass $className {\n    fun init() {\n        println(\"FastGit Explorer\")\n    }\n}"
                    withContext(Dispatchers.Main) {
                        _fileContent.value = content
                        _activeFile.value = fileItem
                        _isLoading.value = false
                        AppLogger.s("CodeEditor", "Opened file in Demo Mode: ${fileItem.name}")
                    }
                } else {
                    val api = RetrofitClient.getService(tokenManager)
                    val details = api.getSingleFileContent(owner, repoName, fileItem.path, _currentBranch.value)
                    val decoded = if (details.encoding == "base64" && details.content != null) {
                        val cleanB64 = details.content.replace("\n", "").replace("\r", "")
                        String(Base64.decode(cleanB64, Base64.DEFAULT), Charsets.UTF_8)
                    } else {
                        details.content ?: ""
                    }
                    val updatedFileItem = fileItem.copy(sha = details.sha ?: fileItem.sha)
                    withContext(Dispatchers.Main) {
                        _fileContent.value = decoded
                        _activeFile.value = updatedFileItem
                        _isLoading.value = false
                        AppLogger.s("CodeEditor", "Successfully fetched file content for ${fileItem.path}")
                    }
                }
            } catch (e: Exception) {
                AppLogger.e("CodeEditor", "Failed to load content for ${fileItem.path}: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    _fileContent.value = "// Error loading file content: ${e.message}"
                    _activeFile.value = fileItem
                    _isLoading.value = false
                }
            }
        }
    }

    fun downloadMediaFileToDevice(mediaFile: ActiveMediaFile, context: Context) {
        if (mediaFile.streamUrl.isBlank()) {
            Toast.makeText(context, "No downloadable URL available for this media file.", Toast.LENGTH_SHORT).show()
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val requestBuilder = Request.Builder().url(mediaFile.streamUrl)
                if (!mediaFile.authToken.isNullOrBlank()) {
                    requestBuilder.header("Authorization", "Bearer ${mediaFile.authToken}")
                }

                val fileName = mediaFile.fileItem.name
                val ext = fileName.substringAfterLast('.', "").lowercase()
                val mimeType = when (ext) {
                    "png" -> "image/png"
                    "jpg", "jpeg" -> "image/jpeg"
                    "gif" -> "image/gif"
                    "webp" -> "image/webp"
                    "bmp" -> "image/bmp"
                    "mp4", "m4v" -> "video/mp4"
                    "mov" -> "video/quicktime"
                    "mkv" -> "video/x-matroska"
                    "webm" -> "video/webm"
                    "avi" -> "video/x-msvideo"
                    "3gp" -> "video/3gpp"
                    else -> if (mediaFile.mediaType == MediaFileType.IMAGE) "image/*" else "video/*"
                }

                var saved = false
                RetrofitClient.getDownloadClient(tokenManager).newCall(requestBuilder.build()).execute().use { response ->
                    val body = response.body
                    if (!response.isSuccessful || body == null) {
                        throw Exception("HTTP ${response.code} ${response.message}")
                    }

                    val buffer = ByteArray(64 * 1024)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val contentValues = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                            put(MediaStore.Downloads.MIME_TYPE, mimeType)
                            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/FastGit")
                            put(MediaStore.Downloads.IS_PENDING, 1)
                        }
                        val resolver = context.contentResolver
                        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
                        if (uri != null) {
                            try {
                                resolver.openOutputStream(uri)?.use { out ->
                                    BufferedInputStream(body.byteStream(), 64 * 1024).use { input ->
                                        BufferedOutputStream(out, 64 * 1024).use { bufferedOut ->
                                            var bytesRead: Int
                                            while (input.read(buffer).also { bytesRead = it } != -1) {
                                                bufferedOut.write(buffer, 0, bytesRead)
                                            }
                                            bufferedOut.flush()
                                        }
                                    }
                                }
                                val doneValues = ContentValues().apply {
                                    put(MediaStore.Downloads.IS_PENDING, 0)
                                }
                                resolver.update(uri, doneValues, null, null)
                                saved = true
                            } catch (e: Exception) {
                                resolver.delete(uri, null, null)
                                throw e
                            }
                        }
                    } else {
                        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        val fastGitDir = File(downloadsDir, "FastGit")
                        if (!fastGitDir.exists()) fastGitDir.mkdirs()
                        val targetFile = File(fastGitDir, fileName)
                        BufferedInputStream(body.byteStream(), 64 * 1024).use { input ->
                            BufferedOutputStream(FileOutputStream(targetFile), 64 * 1024).use { output ->
                                var bytesRead: Int
                                while (input.read(buffer).also { bytesRead = it } != -1) {
                                    output.write(buffer, 0, bytesRead)
                                }
                                output.flush()
                            }
                        }
                        saved = true
                    }
                }

                withContext(Dispatchers.Main) {
                    if (saved) {
                        Toast.makeText(context, "Saved successfully to: Downloads/FastGit/$fileName", Toast.LENGTH_LONG).show()
                        _statusMessage.value = "Downloaded: Downloads/FastGit/$fileName"
                    } else {
                        Toast.makeText(context, "Failed to download: MediaStore write error", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                AppLogger.e("MediaViewer", "Error downloading media file: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Download failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun downloadSingleFileToDevice(fileItem: FileItem, content: String, context: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val targetFile = DownloadUtils.saveTextToDownloads(context, "", fileItem.name, content)
                withContext(Dispatchers.Main) {
                    if (targetFile != null) {
                        Toast.makeText(context, "Saved successfully to: Downloads/FastGit/${fileItem.name}", Toast.LENGTH_LONG).show()
                        _statusMessage.value = "Downloaded: Downloads/FastGit/${fileItem.name}"
                    } else {
                        Toast.makeText(context, "Failed to download: MediaStore write error", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                AppLogger.e("DownloadFile", "Error saving editor file: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Download failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun saveAndCommitFile(fileItem: FileItem, updatedContent: String, commitMessage: String) {
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                _isLoading.value = true
            }
            AppLogger.i("CodeEditor", "Committing changes to '${fileItem.path}' with message: '$commitMessage'")
            try {
                if (tokenManager.isDemoMode()) {
                    withContext(Dispatchers.Main) {
                        _fileContent.value = updatedContent
                        _statusMessage.value = "Changes committed: '$commitMessage'"
                        _isLoading.value = false
                        AppLogger.s("CodeEditor", "Committed file changes in Demo Mode")
                    }
                } else {
                    val api = RetrofitClient.getService(tokenManager)
                    val b64Content = Base64.encodeToString(updatedContent.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    val req = CreateFileRequest(
                        message = commitMessage,
                        content = b64Content,
                        sha = fileItem.sha,
                        branch = _currentBranch.value
                    )
                    api.createOrUpdateFile(owner, repoName, fileItem.path, req)
                    withContext(Dispatchers.Main) {
                        _fileContent.value = updatedContent
                        _statusMessage.value = "File updated and committed successfully!"
                        _isLoading.value = false
                        AppLogger.s("CodeEditor", "Committed file '${fileItem.path}' to GitHub")
                        loadContents(_currentPath.value)
                    }
                }
            } catch (e: Exception) {
                AppLogger.e("CodeEditor", "Failed to commit file '${fileItem.path}': ${e.message}", e)
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Failed to commit: ${e.message}"
                    _isLoading.value = false
                }
            }
        }
    }

    fun createNewFile(fileName: String, initialContent: String, commitMessage: String) {
        createNewFileInDirectory(_currentPath.value, fileName, initialContent, commitMessage)
    }

    fun createNewFileInDirectory(dirPath: String, fileName: String, initialContent: String, commitMessage: String) {
        val fullPath = mergePaths(dirPath, fileName)
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                _isLoading.value = true
            }
            AppLogger.i("FileTree", "Creating new file '$fullPath'")
            try {
                if (tokenManager.isDemoMode()) {
                    val newFile = FileItem(name = fileName, path = fullPath, type = "file", content = initialContent)
                    withContext(Dispatchers.Main) {
                        _treeItems.value = _treeItems.value + newFile
                        _statusMessage.value = "File '$fileName' created!"
                        _isLoading.value = false
                        AppLogger.s("FileTree", "Created new file '$fullPath' in local tree")
                    }
                } else {
                    val api = RetrofitClient.getService(tokenManager)
                    val b64Content = Base64.encodeToString(initialContent.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    val req = CreateFileRequest(
                        message = commitMessage,
                        content = b64Content,
                        branch = _currentBranch.value
                    )
                    api.createOrUpdateFile(owner, repoName, fullPath, req)
                    withContext(Dispatchers.Main) {
                        _statusMessage.value = "File '$fileName' created successfully!"
                        _isLoading.value = false
                        AppLogger.s("FileTree", "Created file '$fullPath' on GitHub branch '${_currentBranch.value}'")
                        loadContents(_currentPath.value)
                    }
                }
            } catch (e: Exception) {
                AppLogger.e("FileTree", "Failed to create file '$fullPath': ${e.message}", e)
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Failed to create file: ${e.message}"
                    _isLoading.value = false
                }
            }
        }
    }

    fun uploadSingleFileToDirectory(fileUri: Uri, targetPath: String, context: Context) {
        var fileName = "uploaded_file"
        try {
            context.contentResolver.query(fileUri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (nameIndex != -1 && cursor.moveToFirst()) {
                    fileName = cursor.getString(nameIndex)
                }
            }
        } catch (e: Exception) {
            AppLogger.e("FileTree", "Error reading selected file name: ${e.message}", e)
        }
        if (fileName == "uploaded_file" && fileUri.path != null) {
            fileName = fileUri.path!!.substringAfterLast('/')
        }

        val fullPath = mergePaths(targetPath, fileName)
        val targetDir = if (fullPath.contains("/")) fullPath.substringBeforeLast("/") else ""

        TransferForegroundService.startSingleFileUpload(
            context = context.applicationContext,
            owner = owner,
            repoName = repoName,
            branch = _currentBranch.value,
            targetPath = targetDir,
            fileUri = fileUri,
            fileName = fileName,
            isDemoMode = tokenManager.isDemoMode()
        )
    }

    fun uploadProjectZip(zipUri: Uri, context: Context) {
        AppLogger.i("ZipUpload", "Starting foreground ZIP upload pipeline for URI: $zipUri")
        TransferForegroundService.startZipUpload(
            context = context.applicationContext,
            owner = owner,
            repoName = repoName,
            branch = _currentBranch.value,
            zipUri = zipUri,
            isDemoMode = tokenManager.isDemoMode()
        )
    }

    fun cancelFileDeletion() {
        deleteJob?.cancel()
        _isDeletingFiles.value = false
        _statusMessage.value = "Deletion cancelled"
        AppLogger.i("Delete", "File deletion process cancelled by user")
    }

    fun deleteItem(item: FileItem) {
        deleteJob?.cancel()
        deleteJob = viewModelScope.launch(Dispatchers.IO) {
            _isDeletingFiles.value = true
            _deleteProgress.value = 0.05f
            _deleteStep.value = "Scanning items to delete..."

            AppLogger.i("Delete", "Starting visual deletion process for: ${item.path}")

            try {
                if (tokenManager.isDemoMode()) {
                    fun collectAllFiles(node: FileItem): List<FileItem> {
                        val files = mutableListOf<FileItem>()
                        if (node.type == "file") {
                            files.add(node)
                        } else {
                            for (child in node.children) {
                                files.addAll(collectAllFiles(child))
                            }
                        }
                        return files
                    }

                    val targetFiles = collectAllFiles(item)
                    val total = if (targetFiles.isNotEmpty()) targetFiles.size else 1
                    var deletedCount = 0

                    if (targetFiles.isEmpty()) {
                        deletedCount = 1
                        _deleteProgress.value = 1.0f
                        _deleteStep.value = "Processing (1/1): ${item.name}"
                        delay(400)
                    } else {
                        for (file in targetFiles) {
                            if (!isActive) break
                            deletedCount++
                            val progressRatio = (deletedCount.toFloat() / total)
                            _deleteProgress.value = progressRatio
                            _deleteStep.value = "Processing ($deletedCount/$total): ${file.path}"
                            delay(120)
                        }
                    }

                    fun removeRecursive(list: List<FileItem>): List<FileItem> {
                        return list.filter { it.path != item.path }.map {
                            if (it.children.isNotEmpty()) it.copy(children = removeRecursive(it.children).toMutableList()) else it
                        }
                    }

                    val updatedTree = removeRecursive(_treeItems.value)
                    withContext(Dispatchers.Main) {
                        _treeItems.value = updatedTree
                        _statusMessage.value = "Deleted '${item.name}'"
                        _isDeletingFiles.value = false
                    }
                    return@launch
                }

                val api = RetrofitClient.getService(tokenManager)

                if (item.type == "dir") {
                    _deleteStep.value = "Scanning directory structure..."
                    _deleteProgress.value = 0.10f

                    // Pass 1: Collect all files to delete recursively
                    val filesToDelete = mutableListOf<FileItem>()
                    suspend fun scanDirectoryForFiles(dirPath: String) {
                        if (!isActive) return
                        val children = try {
                            api.getContents(owner, repoName, dirPath, _currentBranch.value)
                        } catch (e: Exception) {
                            emptyList()
                        }
                        for (child in children) {
                            if (!isActive) return
                            if (child.type == "dir") {
                                scanDirectoryForFiles(child.path)
                            } else {
                                filesToDelete.add(child)
                            }
                        }
                    }

                    scanDirectoryForFiles(item.path)

                    val total = filesToDelete.size
                    AppLogger.i("Delete", "Found $total files to delete inside directory ${item.path}")

                    if (total == 0) {
                        withContext(Dispatchers.Main) {
                            _deleteProgress.value = 1.0f
                            _statusMessage.value = "Directory '${item.name}' is already empty"
                            _isDeletingFiles.value = false
                        }
                        return@launch
                    }

                    var deletedCount = 0
                    for (file in filesToDelete) {
                        if (!isActive) break
                        deletedCount++
                        val progressRatio = 0.15f + (deletedCount.toFloat() / total) * 0.85f
                        _deleteProgress.value = progressRatio
                        _deleteStep.value = "Processing ($deletedCount/$total): ${file.path}"

                        val sha = if (file.sha.isNotBlank()) file.sha else {
                            try {
                                val single = api.getSingleFileContent(owner, repoName, file.path, _currentBranch.value)
                                single.sha
                            } catch (e: Exception) { "" }
                        }

                        val body = mapOf(
                            "message" to "Delete ${file.name} in ${item.path} via FastGit Mobile",
                            "sha" to sha,
                            "branch" to _currentBranch.value
                        )

                        try {
                            api.deleteFile(owner, repoName, file.path, body)
                            AppLogger.s("Delete", "Deleted file ($deletedCount/$total): ${file.path}")
                        } catch (e: Exception) {
                            AppLogger.e("Delete", "Failed to delete file ${file.path}: ${e.message}", e)
                        }
                    }

                    withContext(Dispatchers.Main) {
                        _deleteProgress.value = 1.0f
                        _statusMessage.value = "Deleted folder '${item.name}' ($total files removed)!"
                        _isDeletingFiles.value = false
                        loadContents(_currentPath.value)
                    }

                } else {
                    // Single file deletion with progress dialog
                    _deleteStep.value = "Processing (1/1): ${item.path}"
                    _deleteProgress.value = 0.40f

                    val sha = if (item.sha.isNotBlank()) item.sha else {
                        try {
                            val single = api.getSingleFileContent(owner, repoName, item.path, _currentBranch.value)
                            single.sha
                        } catch (e: Exception) { "" }
                    }

                    val body = mapOf(
                        "message" to "Delete ${item.name} via FastGit Mobile",
                        "sha" to sha,
                        "branch" to _currentBranch.value
                    )

                    val resp = api.deleteFile(owner, repoName, item.path, body)
                    _deleteProgress.value = 1.0f

                    withContext(Dispatchers.Main) {
                        if (resp.isSuccessful) {
                            _statusMessage.value = "Deleted '${item.name}'"
                        } else {
                            _statusMessage.value = "Delete failed: ${resp.errorBody()?.string() ?: resp.message()}"
                        }
                        _isDeletingFiles.value = false
                        loadContents(_currentPath.value)
                    }
                }

            } catch (e: CancellationException) {
                AppLogger.i("Delete", "Deletion job was cancelled")
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Deletion cancelled"
                    _isDeletingFiles.value = false
                    loadContents(_currentPath.value)
                }
            } catch (e: Exception) {
                AppLogger.e("Delete", "Failed to delete ${item.path}: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Failed to delete: ${e.message}"
                    _isDeletingFiles.value = false
                    loadContents(_currentPath.value)
                }
            }
        }
    }

    fun downloadFolderAsZip(folderItem: FileItem, context: Context) {
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                _isLoading.value = true
                _statusMessage.value = "Downloading ${folderItem.name} as ZIP..."
            }

            try {
                val safeName = if (folderItem.name.isNotBlank() && folderItem.name != "..") folderItem.name else repoName
                val fileName = "$safeName.zip"

                if (tokenManager.isDemoMode()) {
                    val demoItems = listOf(
                        FileItem(name = "AndroidManifest.xml", type = "file", content = "<?xml version=\"1.0\"?>\n<manifest/>"),
                        FileItem(name = "MainActivity.kt", type = "file", content = "package com.example\n\nclass MainActivity")
                    )
                    val zip = DownloadUtils.createZipFromFolderItems(context, safeName, demoItems)
                    val bytes = zip.readBytes()
                    val savedFile = DownloadUtils.saveBinaryToDownloads(context, "", fileName, bytes)
                    zip.delete()

                    withContext(Dispatchers.Main) {
                        if (savedFile != null) {
                            _statusMessage.value = "Folder saved successfully to: Downloads/FastGit/$fileName"
                        } else {
                            _statusMessage.value = "Failed to save ZIP to local storage"
                        }
                    }
                    return@launch
                }

                val api = RetrofitClient.getService(tokenManager)

                val isRootOrParent = folderItem.path.isBlank() || folderItem.name == ".." || folderItem.name == repoName || folderItem.name == "root"
                if (isRootOrParent) {
                    try {
                        AppLogger.i("GitHubAPI", "Attempting GitHub zipball download for $owner/$repoName on branch ${_currentBranch.value}")
                        val zipResponse = api.downloadZipball(owner, repoName, _currentBranch.value)
                        if (zipResponse.isSuccessful && zipResponse.body() != null) {
                            val bytes = zipResponse.body()!!.bytes()
                            val savedFile = DownloadUtils.saveBinaryToDownloads(context, "", fileName, bytes)
                            if (savedFile != null) {
                                AppLogger.s("GitHubAPI", "Downloaded zipball successfully and saved to local storage.")
                                withContext(Dispatchers.Main) {
                                    _statusMessage.value = "Exported $fileName successfully to Downloads/FastGit"
                                }
                                return@launch
                            }
                        }
                    } catch (e: Exception) {
                        AppLogger.e("GitHubAPI", "Zipball download failed, falling back to recursive download: ${e.message}", e)
                    }
                }

                val resolvedFiles = fetchFolderFilesRecursively(api, owner, repoName, folderItem.path, _currentBranch.value)
                val zip = DownloadUtils.createZipFromFolderItems(context, safeName, resolvedFiles)
                val bytes = zip.readBytes()
                val savedFile = DownloadUtils.saveBinaryToDownloads(context, "", fileName, bytes)
                zip.delete()

                withContext(Dispatchers.Main) {
                    if (savedFile != null) {
                        _statusMessage.value = "Folder saved successfully to: Downloads/FastGit/$fileName"
                    } else {
                        _statusMessage.value = "Failed to save ZIP to local storage"
                    }
                }

            } catch (e: Exception) {
                AppLogger.e("GitHubAPI", "Error downloading folder zip: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Failed to export ZIP: ${e.message}"
                }
            } finally {
                withContext(Dispatchers.Main) {
                    _isLoading.value = false
                }
            }
        }
    }

    private suspend fun fetchFolderFilesRecursively(
        api: GitHubApiService,
        owner: String,
        repo: String,
        dirPath: String,
        branch: String
    ): List<FileItem> {
        val result = mutableListOf<FileItem>()
        try {
            val items = api.getContents(owner, repo, dirPath, branch)
            for (item in items) {
                if (item.type == "dir") {
                    val subChildren = fetchFolderFilesRecursively(api, owner, repo, item.path, branch)
                    result.add(item.copy(children = subChildren.toMutableList()))
                } else if (item.type == "file") {
                    try {
                        val single = api.getSingleFileContent(owner, repo, item.path, branch)
                        val bytes = if (single.encoding == "base64" && single.content != null) {
                            val cleanB64 = single.content.replace("\n", "").replace("\r", "")
                            Base64.decode(cleanB64, Base64.DEFAULT)
                        } else {
                            single.content?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
                        }
                        result.add(item.copy(byteContent = bytes, content = single.content, sha = single.sha ?: item.sha))
                    } catch (e: Exception) {
                        AppLogger.e("GitHubAPI", "Failed to fetch content for file ${item.path}: ${e.message}", e)
                        result.add(item)
                    }
                }
            }
        } catch (e: Exception) {
            AppLogger.e("GitHubAPI", "Failed to fetch contents for directory '$dirPath': ${e.message}", e)
        }
        return result
    }

    private val _copiedItem = MutableStateFlow<FileItem?>(null)
    val copiedItem: StateFlow<FileItem?> = _copiedItem

    fun copyItem(item: FileItem) {
        _copiedItem.value = item
        _statusMessage.value = "Copied '${item.name}' to clipboard"
    }

    fun pasteCopiedItem(targetPath: String) {
        val item = _copiedItem.value ?: return
        val newFileName = item.name
        val destPath = if (targetPath.isBlank()) newFileName else "$targetPath/$newFileName"
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                _isLoading.value = true
            }
            try {
                if (tokenManager.isDemoMode()) {
                    withContext(Dispatchers.Main) {
                        _statusMessage.value = "Pasted '${item.name}' to /$destPath"
                        _isLoading.value = false
                    }
                } else {
                    val api = RetrofitClient.getService(tokenManager)
                    val contentToPaste = if (item.content != null) {
                        Base64.encodeToString(item.content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    } else {
                        val single = api.getSingleFileContent(owner, repoName, item.path, _currentBranch.value)
                        single.content ?: ""
                    }
                    val req = CreateFileRequest(
                        message = "Paste ${item.name} into /$destPath",
                        content = contentToPaste,
                        branch = _currentBranch.value
                    )
                    api.createOrUpdateFile(owner, repoName, destPath, req)
                    withContext(Dispatchers.Main) {
                        _statusMessage.value = "Pasted '${item.name}' to /$destPath"
                        _isLoading.value = false
                        loadContents(_currentPath.value)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Failed to paste: ${e.message}"
                    _isLoading.value = false
                }
            }
        }
    }

    fun renameItem(item: FileItem, newName: String) {
        if (newName.isBlank() || newName == item.name) return
        val parentDir = if (item.path.contains("/")) item.path.substringBeforeLast("/") else ""
        val newPath = if (parentDir.isBlank()) newName else "$parentDir/$newName"
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                _isLoading.value = true
            }
            try {
                if (tokenManager.isDemoMode()) {
                    withContext(Dispatchers.Main) {
                        _statusMessage.value = "Renamed '${item.name}' to '$newName'"
                        _isLoading.value = false
                    }
                } else {
                    val api = RetrofitClient.getService(tokenManager)
                    val single = api.getSingleFileContent(owner, repoName, item.path, _currentBranch.value)
                    val b64 = single.content ?: ""
                    val sha = single.sha ?: ""
                    val req = CreateFileRequest(
                        message = "Rename ${item.name} -> $newName",
                        content = b64,
                        branch = _currentBranch.value
                    )
                    api.createOrUpdateFile(owner, repoName, newPath, req)
                    val delBody = mapOf("message" to "Remove old ${item.name}", "sha" to sha, "branch" to _currentBranch.value)
                    api.deleteFile(owner, repoName, item.path, delBody)
                    withContext(Dispatchers.Main) {
                        _statusMessage.value = "Renamed to '$newName'"
                        _isLoading.value = false
                        loadContents(_currentPath.value)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Failed to rename: ${e.message}"
                    _isLoading.value = false
                }
            }
        }
    }

    fun performGlobalSearchAndReplace(searchQuery: String, replaceQuery: String, onFinished: (Int, Int) -> Unit) {
        if (searchQuery.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                _isLoading.value = true
                _statusMessage.value = "Searching for '$searchQuery'..."
            }
            try {
                if (tokenManager.isDemoMode()) {
                    withContext(Dispatchers.Main) {
                        _statusMessage.value = "Replaced '$searchQuery' with '$replaceQuery' in 2 files (Demo)"
                        onFinished(2, 5)
                    }
                    return@launch
                }

                val api = RetrofitClient.getService(tokenManager)
                val allFiles = fetchFolderFilesRecursively(api, owner, repoName, "", _currentBranch.value)
                val textFiles = mutableListOf<FileItem>()

                fun collectFiles(items: List<FileItem>) {
                    for (i in items) {
                        if (i.type == "file") textFiles.add(i)
                        if (i.children.isNotEmpty()) collectFiles(i.children)
                    }
                }
                collectFiles(allFiles)

                var filesModified = 0
                var totalOccurrences = 0

                for (file in textFiles) {
                    val rawContent = file.content ?: continue
                    val text = if (file.encoding == "base64") {
                        try { String(Base64.decode(rawContent.replace("\n", "").replace("\r", ""), Base64.DEFAULT), Charsets.UTF_8) } catch (e: Exception) { rawContent }
                    } else rawContent

                    if (text.contains(searchQuery)) {
                        val count = text.split(searchQuery).size - 1
                        totalOccurrences += count
                        val updated = text.replace(searchQuery, replaceQuery)
                        val b64 = Base64.encodeToString(updated.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                        val req = CreateFileRequest(
                            message = "Refactor: Replace '$searchQuery' -> '$replaceQuery' in ${file.name}",
                            content = b64,
                            sha = file.sha,
                            branch = _currentBranch.value
                        )
                        api.createOrUpdateFile(owner, repoName, file.path, req)
                        filesModified++
                    }
                }

                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Replaced $totalOccurrences occurrences across $filesModified files!"
                    onFinished(filesModified, totalOccurrences)
                    loadContents(_currentPath.value)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Search & replace failed: ${e.message}"
                }
            } finally {
                withContext(Dispatchers.Main) {
                    _isLoading.value = false
                }
            }
        }
    }

    fun performSmartPackageRefactor(oldPackage: String, newPackage: String, onFinished: (Int, Int) -> Unit) {
        if (oldPackage.isBlank() || newPackage.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                _isRefactoring.value = true
                _refactorProgress.value = 0.05f
                _refactorStep.value = "Scanning repository files..."
            }

            val oldSlash = oldPackage.replace('.', '/')
            val newSlash = newPackage.replace('.', '/')

            try {
                if (tokenManager.isDemoMode()) {
                    delay(1500)
                    withContext(Dispatchers.Main) {
                        _isRefactoring.value = false
                        _statusMessage.value = "Demo: Refactored $oldPackage -> $newPackage"
                        onFinished(3, 2)
                    }
                    return@launch
                }

                val api = RetrofitClient.getService(tokenManager)
                val allFiles = fetchFolderFilesRecursively(api, owner, repoName, "", _currentBranch.value)
                val textFiles = mutableListOf<FileItem>()

                fun collectFiles(items: List<FileItem>) {
                    for (i in items) {
                        if (i.type == "file") textFiles.add(i)
                        if (i.children.isNotEmpty()) collectFiles(i.children)
                    }
                }
                collectFiles(allFiles)

                val totalFiles = textFiles.size
                var filesMoved = 0
                var filesModified = 0

                textFiles.forEachIndexed { index, file ->
                    val progressRatio = 0.1f + (index.toFloat() / totalFiles) * 0.9f
                    withContext(Dispatchers.Main) {
                        _refactorProgress.value = progressRatio
                        _refactorStep.value = "Processing ($index/$totalFiles): ${file.name}"
                    }

                    val text = if (file.byteContent != null && file.byteContent.isNotEmpty()) {
                        String(file.byteContent, Charsets.UTF_8)
                    } else if (file.content != null) {
                        try {
                            val cleanB64 = file.content.replace("\n", "").replace("\r", "")
                            String(Base64.decode(cleanB64, Base64.DEFAULT), Charsets.UTF_8)
                        } catch (e: Exception) {
                            file.content
                        }
                    } else {
                        return@forEachIndexed
                    }

                    val hasTextMatch = text.contains(oldPackage)
                    val isSourceFile = file.path.contains("src/main/java/") || file.path.contains("src/main/kotlin/")
                    val isInsidePackageDir = file.path.contains(oldSlash)

                    if (hasTextMatch || isInsidePackageDir) {
                        val updatedText = text.replace(oldPackage, newPackage)
                        val b64 = Base64.encodeToString(updatedText.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

                        if (isSourceFile || isInsidePackageDir) {
                            val srcRoot = if (file.path.contains("src/main/java/")) {
                                file.path.substringBefore("src/main/java/") + "src/main/java/"
                            } else if (file.path.contains("src/main/kotlin/")) {
                                file.path.substringBefore("src/main/kotlin/") + "src/main/kotlin/"
                            } else {
                                ""
                            }

                            val newPath = if (srcRoot.isNotEmpty()) {
                                val fileName = file.path.substringAfterLast('/')
                                srcRoot + newSlash + "/" + fileName
                            } else {
                                file.path.replace(oldSlash, newSlash)
                            }

                            withContext(Dispatchers.Main) {
                                _refactorStep.value = "Moving: ${file.name} to /$newPath"
                            }

                            val createReq = CreateFileRequest(
                                message = "Refactor: Move & update to /$newPath",
                                content = b64,
                                branch = _currentBranch.value
                            )
                            api.createOrUpdateFile(owner, repoName, newPath, createReq)

                            val deleteBody = mapOf(
                                "message" to "Refactor: Delete deprecated path /${file.path}",
                                "sha" to file.sha,
                                "branch" to _currentBranch.value
                            )
                            api.deleteFile(owner, repoName, file.path, deleteBody)

                            filesMoved++
                        } else {
                            withContext(Dispatchers.Main) {
                                _refactorStep.value = "Updating configurations in: ${file.name}"
                            }

                            val updateReq = CreateFileRequest(
                                message = "Refactor: Update package reference in /${file.path}",
                                content = b64,
                                sha = file.sha,
                                branch = _currentBranch.value
                            )
                            api.createOrUpdateFile(owner, repoName, file.path, updateReq)

                            filesModified++
                        }
                    }
                }

                withContext(Dispatchers.Main) {
                    _isRefactoring.value = false
                    _statusMessage.value = "Refactored! Moved $filesMoved files, updated $filesModified configurations."
                    onFinished(filesMoved, filesModified)
                    loadContents(_currentPath.value)
                }

            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _isRefactoring.value = false
                    _statusMessage.value = "Refactoring failed: ${e.message}"
                }
            }
        }
    }

    fun switchBranch(branchName: String) {
        _currentBranch.value = branchName
        loadContents("")
        loadCommits()
    }

    fun createBranch(newBranchName: String) {
        viewModelScope.launch {
            try {
                if (tokenManager.isDemoMode()) {
                    _branches.value = _branches.value + Branch(newBranchName)
                    _currentBranch.value = newBranchName
                    _statusMessage.value = "Branch '$newBranchName' created!"
                } else {
                    val api = RetrofitClient.getService(tokenManager)
                    val commits = api.getCommits(owner, repoName, _currentBranch.value)
                    val latestSha = commits.firstOrNull()?.sha ?: "main"
                    api.createBranch(owner, repoName, mapOf("ref" to "refs/heads/$newBranchName", "sha" to latestSha))
                    _branches.value = _branches.value + Branch(newBranchName)
                    _currentBranch.value = newBranchName
                    _statusMessage.value = "Branch '$newBranchName' created!"
                }
            } catch (e: Exception) {
                _statusMessage.value = "Failed to create branch: ${e.message}"
            }
        }
    }

    fun loadCommits() {
        if (tokenManager.isDemoMode()) return
        viewModelScope.launch {
            try {
                val api = RetrofitClient.getService(tokenManager)
                _commits.value = api.getCommits(owner, repoName, _currentBranch.value)
            } catch (e: Exception) { }
        }
    }

    fun loadPullRequests() {
        if (tokenManager.isDemoMode()) return
        viewModelScope.launch {
            try {
                val api = RetrofitClient.getService(tokenManager)
                _pullRequests.value = api.getPullRequests(owner, repoName)
            } catch (e: Exception) { }
        }
    }

    fun createPullRequest(title: String, head: String, base: String, body: String) {
        viewModelScope.launch {
            try {
                if (tokenManager.isDemoMode()) {
                    val pr = PullRequest(id = System.currentTimeMillis(), number = _pullRequests.value.size + 1, title = title, body = body, user = User(login = owner))
                    _pullRequests.value = listOf(pr) + _pullRequests.value
                    _statusMessage.value = "Pull Request #${pr.number} created!"
                } else {
                    val api = RetrofitClient.getService(tokenManager)
                    val pr = api.createPullRequest(owner, repoName, CreatePRRequest(title, head, base, body))
                    _pullRequests.value = listOf(pr) + _pullRequests.value
                    _statusMessage.value = "Pull Request #${pr.number} created!"
                }
            } catch (e: Exception) {
                _statusMessage.value = "PR creation failed: ${e.message}"
            }
        }
    }

    fun loadIssues() {
        if (tokenManager.isDemoMode()) return
        viewModelScope.launch {
            try {
                val api = RetrofitClient.getService(tokenManager)
                _issues.value = api.getIssues(owner, repoName)
            } catch (e: Exception) { }
        }
    }

    fun createIssue(title: String, body: String) {
        viewModelScope.launch {
            try {
                if (tokenManager.isDemoMode()) {
                    val issue = Issue(id = System.currentTimeMillis(), number = _issues.value.size + 1, title = title, body = body, user = User(login = owner))
                    _issues.value = listOf(issue) + _issues.value
                    _statusMessage.value = "Issue #${issue.number} created!"
                } else {
                    val api = RetrofitClient.getService(tokenManager)
                    val issue = api.createIssue(owner, repoName, CreateIssueRequest(title, body))
                    _issues.value = listOf(issue) + _issues.value
                    _statusMessage.value = "Issue #${issue.number} created!"
                }
            } catch (e: Exception) {
                _statusMessage.value = "Issue creation failed: ${e.message}"
            }
        }
    }

    fun loadWorkflows() {
        if (tokenManager.isDemoMode()) return
        viewModelScope.launch {
            try {
                val api = RetrofitClient.getService(tokenManager)
                _workflows.value = api.getWorkflows(owner, repoName).workflows
                _workflowRuns.value = api.getWorkflowRuns(owner, repoName).workflowRuns
            } catch (e: Exception) { }
        }
    }

    fun fetchWorkflowRunLogs(runId: Long) {
        pollingJob?.cancel()

        if (tokenManager.isDemoMode()) {
            _isLogsLoading.value = true
            viewModelScope.launch {
                delay(1200)
                _workflowLogs.value = """
                    [Actions] Initializing build agent workspace environment...
                    [CI/CD] Triggered run matching standard Kotlin-Android compilation sequence.
                    [Gradle] Executing job tasks: ':app:compileDebugKotlin' and ':app:bundleDebugClasses'
                    [Compiler] Scanned 34 project code sources with warnings: 0, errors: 0.
                    [Artifact] app-debug.apk bundle successfully constructed (Size: 3.42 MB).
                    [Finished] Process session completed cleanly.
                """.trimIndent()
                _isLogsLoading.value = false
            }
            return
        }

        _isLogsLoading.value = true
        _workflowLogs.value = "Retrieving workflow build parameters..."

        pollingJob = viewModelScope.launch(Dispatchers.IO) {
            var shouldContinuePolling = true
            var isFirstFetch = true

            while (shouldContinuePolling) {
                try {
                    val api = RetrofitClient.getService(tokenManager)
                    val jobsResponse = api.getWorkflowRunJobs(owner, repoName, runId)
                    val jobs = jobsResponse.jobs ?: emptyList()

                    if (jobs.isEmpty()) {
                        withContext(Dispatchers.Main) {
                            _workflowLogs.value = "No build jobs detected for this workflow run."
                        }
                        shouldContinuePolling = false
                    } else {
                        val combinedLogs = StringBuilder()
                        var anyJobActive = false

                        for (job in jobs) {
                            if (job.status != "completed") {
                                anyJobActive = true
                            }

                            combinedLogs.append("--- JOB STEP: ${job.name} (Status: ${job.status}, Conclusion: ${job.conclusion ?: "pending"}) ---\n")
                            try {
                                val logBody = api.getJobLogs(owner, repoName, job.id)
                                val logText = logBody.use { body ->
                                    body.charStream().buffered().readText()
                                }
                                combinedLogs.append(logText)
                            } catch (e: Exception) {
                                if (e is retrofit2.HttpException && e.code() == 404) {
                                    combinedLogs.append("[Active Job Build Steps]\n")
                                    combinedLogs.append("--------------------------------------------------\n")
                                    val steps = job.steps ?: emptyList()
                                    if (steps.isEmpty()) {
                                        combinedLogs.append("Initializing build runner steps...\n")
                                    } else {
                                        for (step in steps) {
                                            val statusIcon = when (step.status) {
                                                "completed" -> if (step.conclusion == "success") "✔" else "✘"
                                                "in_progress" -> "⟳"
                                                else -> "○"
                                            }
                                            val conclusionText = if (step.conclusion != null) {
                                                " (${step.conclusion})"
                                            } else ""
                                            combinedLogs.append("$statusIcon ${step.number}. ${step.name} - ${step.status}$conclusionText\n")
                                        }
                                    }
                                    combinedLogs.append("--------------------------------------------------\n")
                                    combinedLogs.append("(Live build is in-progress. Full raw logs will be finalized on completion.)\n")
                                } else {
                                    combinedLogs.append("Unable to retrieve logs for step execution: ${e.message}\n")
                                }
                            }
                            combinedLogs.append("\n")
                        }

                        val resultString = combinedLogs.toString()
                        withContext(Dispatchers.Main) {
                            _workflowLogs.value = resultString
                        }

                        if (!anyJobActive) {
                            shouldContinuePolling = false
                        }
                    }
                } catch (e: Exception) {
                    AppLogger.e("WorkflowLogs", "Active polling cycle failed: ${e.message}", e)
                    if (isFirstFetch) {
                        withContext(Dispatchers.Main) {
                            _workflowLogs.value = "Workflow logs retrieve error: ${e.message}"
                        }
                        shouldContinuePolling = false
                    }
                } finally {
                    if (isFirstFetch) {
                        withContext(Dispatchers.Main) {
                            _isLogsLoading.value = false
                        }
                        isFirstFetch = false
                    }
                }

                if (shouldContinuePolling) {
                    delay(3000)
                }
            }
        }
    }

    fun downloadWorkflowRunLogs(runId: Long, runNumber: Int, context: Context) {
        val logs = _workflowLogs.value
        if (logs.isNullOrBlank()) {
            Toast.makeText(context, "Request log parameters first to trigger download.", Toast.LENGTH_SHORT).show()
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val fastGitDir = File(downloadsDir, "FastGit/Logs")
                if (!fastGitDir.exists()) {
                    fastGitDir.mkdirs()
                }
                val targetFile = File(fastGitDir, "build_run_${runNumber}.txt")
                targetFile.writeText(logs)

                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Saved log report to: Downloads/FastGit/Logs/build_run_${runNumber}.txt", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                AppLogger.e("DownloadLogs", "Error exporting logs to storage: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Log download failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun copyWorkflowLogsDirect(runId: Long, context: Context) {
        if (tokenManager.isDemoMode()) {
            val mockLogs = """
                [Actions] Initializing build agent workspace environment...
                [CI/CD] Triggered run matching standard Kotlin-Android compilation sequence.
                [Gradle] Executing job tasks: ':app:compileDebugKotlin' and ':app:bundleDebugClasses'
                [Compiler] Scanned 34 project code sources with warnings: 0, errors: 0.
                [Artifact] app-debug.apk bundle successfully constructed (Size: 3.42 MB).
                [Finished] Process session completed cleanly.
            """.trimIndent()
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("Build Logs", mockLogs)
            clipboard.setPrimaryClip(clip)
            Toast.makeText(context, "Build logs copied to clipboard!", Toast.LENGTH_SHORT).show()
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                _isLoading.value = true
            }
            try {
                val api = RetrofitClient.getService(tokenManager)
                val jobsResponse = api.getWorkflowRunJobs(owner, repoName, runId)
                val jobs = jobsResponse.jobs ?: emptyList()
                if (jobs.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "No jobs available to extract logs.", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                val combinedLogs = StringBuilder()
                for (job in jobs) {
                    combinedLogs.append("--- JOB STEP: ${job.name} (Status: ${job.status}, Conclusion: ${job.conclusion ?: "pending"}) ---\n")
                    try {
                        val logBody = api.getJobLogs(owner, repoName, job.id)
                        val logText = logBody.use { body ->
                            body.charStream().buffered().readText()
                        }
                        combinedLogs.append(logText)
                    } catch (e: Exception) {
                        if (e is retrofit2.HttpException && e.code() == 404) {
                            combinedLogs.append("[Active Job Build Steps]\n")
                            combinedLogs.append("--------------------------------------------------\n")
                            val steps = job.steps ?: emptyList()
                            if (steps.isEmpty()) {
                                combinedLogs.append("Initializing build runner steps...\n")
                            } else {
                                for (step in steps) {
                                    val statusIcon = when (step.status) {
                                        "completed" -> if (step.conclusion == "success") "✔" else "✘"
                                        "in_progress" -> "⟳"
                                        else -> "○"
                                    }
                                    val conclusionText = if (step.conclusion != null) {
                                        " (${step.conclusion})"
                                    } else ""
                                    combinedLogs.append("$statusIcon ${step.number}. ${step.name} - ${step.status}$conclusionText\n")
                                }
                            }
                            combinedLogs.append("--------------------------------------------------\n")
                            combinedLogs.append("(Live build is in-progress. Full raw logs will be finalized on completion.)\n")
                        } else {
                            combinedLogs.append("Unable to copy logs for this step: ${e.message}\n")
                        }
                    }
                    combinedLogs.append("\n")
                }

                val resultText = combinedLogs.toString()
                withContext(Dispatchers.Main) {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = ClipData.newPlainText("Build Logs", resultText)
                    clipboard.setPrimaryClip(clip)
                    Toast.makeText(context, "Build logs copied to clipboard successfully!", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Failed to capture build logs: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            } finally {
                withContext(Dispatchers.Main) {
                    _isLoading.value = false
                }
            }
        }
    }

    fun downloadWorkflowArtifacts(runId: Long, context: Context) {
        AppLogger.i("Artifacts", "Starting foreground fast artifact download for run ID: $runId")
        TransferForegroundService.startArtifactDownload(
            context = context.applicationContext,
            owner = owner,
            repoName = repoName,
            runId = runId,
            isDemoMode = tokenManager.isDemoMode()
        )
    }

    fun clearWorkflowLogs() {
        _workflowLogs.value = null
        pollingJob?.cancel()
    }

    fun triggerWorkflow(workflowId: Long) {
        viewModelScope.launch {
            try {
                if (tokenManager.isDemoMode()) {
                    _statusMessage.value = "Workflow triggered successfully!"
                } else {
                    val api = RetrofitClient.getService(tokenManager)
                    api.dispatchWorkflow(owner, repoName, workflowId, mapOf("ref" to _currentBranch.value))
                    _statusMessage.value = "Workflow dispatch signal sent to GitHub Actions!"
                }
            } catch (e: Exception) {
                _statusMessage.value = "Failed to dispatch workflow: ${e.message}"
            }
        }
    }

    fun loadReleases() {
        if (tokenManager.isDemoMode()) return
        viewModelScope.launch {
            try {
                val api = RetrofitClient.getService(tokenManager)
                _releases.value = api.getReleases(owner, repoName)
            } catch (e: Exception) { }
        }
    }

    fun cancelZipUpload() {
        _isUploadingZip.value = false
        TransferForegroundService.cancelActiveTransfer(getApplication())
        _statusMessage.value = "Upload cancelled"
    }

    fun clearStatus() {
        _statusMessage.value = null
    }

    fun closeActiveFile() {
        _activeFile.value = null
        _fileContent.value = ""
    }

    fun closeActiveMediaFile() {
        _activeMediaFile.value = null
    }

    fun searchAndJumpToPath(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            _isLoading.value = true
            _statusMessage.value = "Searching deeply for '$query'..."
            try {
                if (tokenManager.isDemoMode()) {
                    val fullTree = getSampleAndroidProjectTree()
                    val matchedItem = findItemInTreeRecursively(fullTree, query)
                    if (matchedItem != null) {
                        val targetPath = if (matchedItem.type == "dir") {
                            matchedItem.path
                        } else {
                            if (matchedItem.path.contains("/")) {
                                matchedItem.path.substringBeforeLast("/")
                            } else {
                                ""
                            }
                        }
                        AppLogger.s("SearchExplorer", "Found match: '${matchedItem.path}'. Navigating to '$targetPath'")
                        navigateToDirectory(targetPath)
                    } else {
                        _statusMessage.value = "No match found for '$query'"
                    }
                } else {
                    val api = RetrofitClient.getService(tokenManager)
                    val branchRef = _currentBranch.value
                    AppLogger.i("GitHubAPI", "Fetching recursive tree for branch: $branchRef")
                    val response = api.getRecursiveTree(owner, repoName, branchRef)

                    val matchedEntry = response.tree.find { entry ->
                        val name = entry.path.substringAfterLast('/')
                        name.contains(query, ignoreCase = true)
                    }

                    if (matchedEntry != null) {
                        val targetPath = if (matchedEntry.type == "tree") {
                            matchedEntry.path
                        } else {
                            if (matchedEntry.path.contains("/")) {
                                matchedEntry.path.substringBeforeLast("/")
                            } else {
                                ""
                            }
                        }
                        AppLogger.s("SearchExplorer", "Deep search found: '${matchedEntry.path}'. Navigating to '$targetPath'")
                        navigateToDirectory(targetPath)
                    } else {
                        _statusMessage.value = "No match found for '$query'"
                        AppLogger.i("SearchExplorer", "No deep match found for query: '$query'")
                    }
                }
            } catch (e: Exception) {
                AppLogger.e("SearchExplorer", "Deep search failed: ${e.message}", e)
                _statusMessage.value = "Search failed: ${e.message}"
            } finally {
                _isLoading.value = false
            }
        }
    }

    private fun findItemInTreeRecursively(items: List<FileItem>, query: String): FileItem? {
        for (item in items) {
            if (item.name.contains(query, ignoreCase = true)) {
                return item
            }
            if (item.children.isNotEmpty()) {
                val found = findItemInTreeRecursively(item.children, query)
                if (found != null) return found
            }
        }
        return null
    }

    fun getDeepestSingleDirectoryPath(item: FileItem): String {
        var current = item
        while (current.type == "dir" && current.children.size == 1 && current.children.first().type == "dir") {
            current = current.children.first()
        }
        return current.path
    }

    override fun onCleared() {
        super.onCleared()
        pollingJob?.cancel()
        deleteJob?.cancel()
    }
}

data class WorkflowRunJobsResponse(val jobs: List<WorkflowJob>?)

data class WorkflowJob(
    val id: Long,
    val name: String,
    val status: String,
    val conclusion: String?,
    val steps: List<WorkflowStep>? = emptyList()
)

data class WorkflowStep(
    val name: String,
    val status: String,
    val conclusion: String?,
    val number: Int
)

fun buildFileTreeFromScannedFiles(scannedFiles: List<ZipUtils.ExtractedFileInfo>): List<FileItem> {
    if (scannedFiles.isEmpty()) return emptyList()

    val firstSegments = scannedFiles.mapNotNull {
        val parts = it.relativePath.split('/')
        if (parts.size > 1) parts[0] else null
    }
    val commonRoot = if (firstSegments.isNotEmpty() && firstSegments.distinct().size == 1 && scannedFiles.all { it.relativePath.contains('/') }) {
        firstSegments.first()
    } else null

    val rootList = mutableListOf<FileItem>()

    fun getOrCreateDir(parentList: MutableList<FileItem>, dirName: String, fullPath: String): FileItem {
        var dir = parentList.find { it.name == dirName && it.type == "dir" }
        if (dir == null) {
            dir = FileItem(
                name = dirName,
                path = fullPath,
                type = "dir",
                children = mutableListOf()
            )
            parentList.add(dir)
        }
        return dir
    }

    for (file in scannedFiles) {
        val cleanPath = if (commonRoot != null && file.relativePath.startsWith("$commonRoot/")) {
            file.relativePath.removePrefix("$commonRoot/")
        } else {
            file.relativePath
        }

        val parts = cleanPath.split('/')
        var currentParentList = rootList
        var currentPathAcc = ""

        for (i in 0 until parts.size - 1) {
            val part = parts[i]
            currentPathAcc = if (currentPathAcc.isEmpty()) part else "$currentPathAcc/$part"
            val dirNode = getOrCreateDir(currentParentList, part, currentPathAcc)
            currentParentList = dirNode.children
        }

        val fileName = parts.last()
        val filePath = cleanPath
        val decodedContent = try {
            val bytes = Base64.decode(file.contentBase64, Base64.DEFAULT)
            String(bytes, Charsets.UTF_8)
        } catch (e: Exception) {
            "// Binary content: ${file.relativePath}"
        }

        val fileNode = FileItem(
            name = fileName,
            path = filePath,
            type = "file",
            size = decodedContent.length.toLong(),
            content = decodedContent
        )
        currentParentList.add(fileNode)
    }

    return rootList
}

fun getSampleAndroidProjectTree(): List<FileItem> {
    return listOf(
        FileItem(
            name = ".github",
            path = ".github",
            type = "dir",
            children = mutableListOf(
                FileItem(name = "workflows", path = ".github/workflows", type = "dir", children = mutableListOf(
                    FileItem(name = "android.yml", path = ".github/workflows/android.yml", type = "file", content = "name: Android CI\non: [push]\njobs:\n  build:\n    runs-on: ubuntu-latest\n    steps:\n    - uses: actions/checkout@v3\n    - name: set up JDK\n      uses: actions/setup-java@v3\n    - name: Build with Gradle\n      run: ./gradlew build")
                ))
            )
        ),
        FileItem(
            name = "app",
            path = "app",
            type = "dir",
            children = mutableListOf(
                FileItem(
                    name = "src",
                    path = "app/src",
                    type = "dir",
                    children = mutableListOf(
                        FileItem(
                            name = "main",
                            path = "app/src/main",
                            type = "dir",
                            children = mutableListOf(
                                FileItem(name = "AndroidManifest.xml", path = "app/src/main/AndroidManifest.xml", type = "file", content = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\">\n    <application\n        android:allowBackup=\"true\"\n        android:label=\"@string/app_name\"\n        android:supportsRtl=\"true\">\n        <activity android:name=\".MainActivity\" android:exported=\"true\"/>\n    </application>\n</manifest>"),
                                FileItem(
                                    name = "java",
                                    path = "app/src/main/java",
                                    type = "dir",
                                    children = mutableListOf(
                                        FileItem(name = "MainActivity.kt", path = "app/src/main/java/MainActivity.kt", type = "file", content = "package com.vineyard.fastgit.app\n\nimport android.os.Bundle\nimport androidx.activity.ComponentActivity\n\nclass MainActivity : ComponentActivity() {\n    override fun onCreate(savedInstanceState: Bundle?) {\n        super.onCreate(savedInstanceState)\n        println(\"Welcome to FastGit\")\n    }\n}")
                                    )
                                ),
                                FileItem(name = "res", path = "app/src/main/res", type = "dir", children = mutableListOf(
                                    FileItem(name = "values", path = "app/src/main/res/values", type = "dir", children = mutableListOf(
                                        FileItem(name = "strings.xml", path = "app/src/main/res/values/strings.xml", type = "file", content = "<resources>\n    <string name=\"app_name\">FastGit</string>\n</resources>")
                                    ))
                                ))
                            )
                        )
                    )
                ),
                FileItem(name = "build.gradle.kts", path = "app/build.gradle.kts", type = "file", content = "plugins {\n    alias(libs.plugins.android.application)\n    alias(libs.plugins.kotlin.compose)\n}\n\nandroid {\n    namespace = \"com.vineyard.fastgit.app\"\n    compileSdk = 36\n}")
            )
        ),
        FileItem(name = "build.gradle.kts", path = "build.gradle.kts", type = "file", content = "// Top-level build file\nplugins {\n    alias(libs.plugins.android.application) apply false\n}"),
        FileItem(name = "settings.gradle.kts", path = "settings.gradle.kts", type = "file", content = "rootProject.name = \"FastGit\"\ninclude(\":app\")"),
        FileItem(name = "README.md", path = "README.md", type = "file", content = "# FastGit Android Client\n\nA modern GitHub repository manager for Android developers.")
    )
}

private fun getSamplePullRequests(): List<PullRequest> {
    return listOf(
        PullRequest(id = 1, number = 4, title = "Refactor file explorer tree nodes for fast collapse", state = "open", user = User(login = "developer_android"), createdAt = "2 days ago"),
        PullRequest(id = 2, number = 3, title = "Add OAuth Token auto-refresh support", state = "closed", user = User(login = "octocat"), createdAt = "1 week ago", merged = true)
    )
}

private fun getSampleIssues(): List<Issue> {
    return listOf(
        Issue(id = 1, number = 12, title = "Support syntax highlighting for Gradle KTS files", state = "open", user = User(login = "developer_android"), createdAt = "3 hours ago"),
        Issue(id = 2, number = 9, title = "ZIP upload percentage counter animation smooth scroll", state = "open", user = User(login = "octocat"), createdAt = "Yesterday")
    )
}