package com.vineyard.fastgit.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.vineyard.fastgit.app.models.Repository
import com.vineyard.fastgit.app.ui.components.AccountsBottomSheet
import com.vineyard.fastgit.app.ui.components.ContactUsFullScreenDialog
import com.vineyard.fastgit.app.ui.components.SettingsHelpContent
import com.vineyard.fastgit.app.ui.theme.*
import com.vineyard.fastgit.app.viewmodel.AuthViewModel
import com.vineyard.fastgit.app.viewmodel.SettingsViewModel

private data class SettingsTab(val label: String, val icon: ImageVector)

@Composable
fun SettingsScreen(
    settingsViewModel: SettingsViewModel,
    authViewModel: AuthViewModel,
    onLogout: () -> Unit
) {
    val context = LocalContext.current
    val themeMode by settingsViewModel.themeMode.collectAsState()
    val cacheSize by settingsViewModel.cacheSize.collectAsState()

    // Multi-Account States
    val accounts by authViewModel.accounts.collectAsState()
    val activeAccount by authViewModel.activeAccount.collectAsState()
    val currentUser by authViewModel.user.collectAsState()

    // Propagation Feature States
    val repositories by settingsViewModel.repositories.collectAsState()
    val savedAliases by settingsViewModel.savedAliases.collectAsState()
    val statusMessage by settingsViewModel.statusMessage.collectAsState()
    val isLoading by settingsViewModel.isLoading.collectAsState()

    // Raw URL Downloader Feature States
    val repoDirectories by settingsViewModel.repoDirectories.collectAsState()
    val isDownloadingUrls by settingsViewModel.isDownloadingUrls.collectAsState()
    val downloadStep by settingsViewModel.downloadStep.collectAsState()
    val searchedFileMatches by settingsViewModel.searchedFileMatches.collectAsState()
    val isSearchingFiles by settingsViewModel.isSearchingFiles.collectAsState()

    // Bulk Repository Visibility Feature States
    val isUpdatingVisibility by settingsViewModel.isUpdatingVisibility.collectAsState()
    val visibilityProgressStep by settingsViewModel.visibilityProgressStep.collectAsState()
    val visibilityProgress by settingsViewModel.visibilityProgress.collectAsState()

    // Contact Us Feature States
    val isSendingContact by settingsViewModel.isSendingContact.collectAsState()
    val contactSubmitSuccess by settingsViewModel.contactSubmitSuccess.collectAsState()
    val contactErrorMessage by settingsViewModel.contactErrorMessage.collectAsState()

    var showLogoutDialog by remember { mutableStateOf(false) }
    var showAccountsSheet by remember { mutableStateOf(false) }
    var showContactUsScreen by remember { mutableStateOf(false) }

    // Local Form Input States
    var showCreateForm by remember { mutableStateOf(false) }
    var aliasInput by remember { mutableStateOf("") }
    var keystoreBase64Input by remember { mutableStateOf("") }
    var keystorePasswordInput by remember { mutableStateOf("") }
    var keyAliasInput by remember { mutableStateOf("") }
    var keyPasswordInput by remember { mutableStateOf("") }

    // Local Dropdowns States (Secret Propagation)
    var selectedRepo by remember { mutableStateOf<Repository?>(null) }
    var selectedAlias by remember { mutableStateOf("") }
    var repoDropdownExpanded by remember { mutableStateOf(false) }
    var aliasDropdownExpanded by remember { mutableStateOf(false) }

    // Local Dropdowns & Enhancement States (Raw URL Downloader)
    var selectedDownloaderRepo by remember { mutableStateOf<Repository?>(null) }
    var selectedDownloaderDir by remember { mutableStateOf("") }
    var downloaderRepoDropdownExpanded by remember { mutableStateOf(false) }
    var downloaderDirDropdownExpanded by remember { mutableStateOf(false) }
    var isRawDownloaderExpanded by remember { mutableStateOf(true) }
    var isDropdownRepoSearchOpen by remember { mutableStateOf(false) }
    var dropdownRepoSearchQuery by remember { mutableStateOf("") }
    var isSingleFileSearchOpen by remember { mutableStateOf(false) }
    var singleFileSearchQuery by remember { mutableStateOf("") }

    // Bulk Repository Visibility States
    var isBulkVisibilityExpanded by remember { mutableStateOf(true) }
    var bulkRepoFilterQuery by remember { mutableStateOf("") }
    var selectedBulkRepoIds by remember { mutableStateOf(setOf<Long>()) }
    var pendingBulkVisibilityPrivate by remember { mutableStateOf<Boolean?>(null) }

    // Navigation Tab Selection State
    var selectedTabIndex by remember { mutableIntStateOf(0) }

    val tabs = listOf(
        SettingsTab("App", Icons.Default.Tune),
        SettingsTab("Keys", Icons.Default.VpnKey),
        SettingsTab("URLs", Icons.Default.CloudDownload),
        SettingsTab("Auth", Icons.Default.Security),
        SettingsTab("Help", Icons.AutoMirrored.Filled.HelpOutline),
        SettingsTab("About", Icons.Default.Info)
    )

    // Status / Messages Handler
    statusMessage?.let { msg ->
        LaunchedEffect(msg) {
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            settingsViewModel.clearStatus()
        }
    }

    LaunchedEffect(contactSubmitSuccess) {
        if (contactSubmitSuccess) {
            showContactUsScreen = false
            settingsViewModel.resetContactState()
        }
    }

    // Refresh repository list automatically when opening Keys or URLs tab
    LaunchedEffect(selectedTabIndex) {
        if (selectedTabIndex == 1 || selectedTabIndex == 2) {
            settingsViewModel.loadUserRepositories()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Screen Title Area
        Text(
            text = "Settings",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
        )

        // Tab Selector Row
        TabRow(
            selectedTabIndex = selectedTabIndex,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.primary,
            indicator = { tabPositions ->
                TabRowDefaults.SecondaryIndicator(
                    modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTabIndex]),
                    color = MaterialTheme.colorScheme.primary
                )
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            tabs.forEachIndexed { index, tab ->
                val isSelected = selectedTabIndex == index
                val tabColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                Tab(
                    selected = isSelected,
                    onClick = { selectedTabIndex = index },
                    icon = {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = tabColor,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    text = {
                        Text(
                            text = tab.label,
                            fontSize = 10.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = tabColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }

        // Active Section Content Area
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when (selectedTabIndex) {
                0 -> {
                    // General Preferences Card
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = ButtonDefaults.outlinedButtonBorder(enabled = true),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text(
                                text = "App Preferences",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 14.sp
                            )

                            SettingsRow(
                                icon = Icons.Default.Palette,
                                title = "Theme Mode",
                                subtitle = themeMode,
                                onClick = {
                                    val next = when (themeMode.trim().lowercase()) {
                                        "dark" -> "Light"
                                        "light" -> "System"
                                        else -> "Dark"
                                    }
                                    settingsViewModel.setTheme(next)
                                }
                            )

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                            SettingsRow(
                                icon = Icons.Default.FolderZip,
                                title = "Downloads Directory",
                                subtitle = "Internal Storage / Downloads / FastGit",
                                onClick = {}
                            )

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                            SettingsRow(
                                icon = Icons.Default.CleaningServices,
                                title = "Clear Cache",
                                subtitle = "Cached trees and offline DB ($cacheSize)",
                                onClick = { settingsViewModel.clearCache() }
                            )
                        }
                    }
                }

                1 -> {
                    // Keystore & Secrets Propagation Manager Card
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = ButtonDefaults.outlinedButtonBorder(enabled = true),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text(
                                text = "Automated Keystore Secrets",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 14.sp
                            )

                            Text(
                                text = "Persist build credentials locally and auto-propagate them as Actions Secrets to newly imported repositories.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                            )

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                            // Sub-Section 1: Propagate to GitHub Repository Form
                            Text(
                                text = "Propagate Credentials to GitHub",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )

                            // Select Target Repository Dropdown
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { repoDropdownExpanded = true },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = selectedRepo?.fullName ?: "Select Target Repository",
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    }
                                }
                                DropdownMenu(
                                    expanded = repoDropdownExpanded,
                                    onDismissRequest = { repoDropdownExpanded = false },
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.surface)
                                        .fillMaxWidth(0.85f)
                                        .heightIn(max = 360.dp)
                                ) {
                                    repositories.forEach { repo ->
                                        DropdownMenuItem(
                                            text = { Text(repo.fullName, color = MaterialTheme.colorScheme.onSurface) },
                                            onClick = {
                                                selectedRepo = repo
                                                repoDropdownExpanded = false
                                            }
                                        )
                                    }
                                }
                            }

                            // Select Keystore Profile Alias Dropdown
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { aliasDropdownExpanded = true },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (selectedAlias.isEmpty()) "Select Keystore Alias Profile" else selectedAlias,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    }
                                }
                                DropdownMenu(
                                    expanded = aliasDropdownExpanded,
                                    onDismissRequest = { aliasDropdownExpanded = false },
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.surface)
                                        .fillMaxWidth(0.85f)
                                ) {
                                    savedAliases.forEach { alias ->
                                        DropdownMenuItem(
                                            text = { Text(alias, color = MaterialTheme.colorScheme.onSurface) },
                                            onClick = {
                                                selectedAlias = alias
                                                aliasDropdownExpanded = false
                                            }
                                        )
                                    }
                                }
                            }

                            // Deploy Propagation Action Button
                            Button(
                                onClick = {
                                    selectedRepo?.let { repo ->
                                        settingsViewModel.propagateKeystoreToRepository(
                                            targetRepoOwner = repo.owner?.login ?: "",
                                            targetRepoName = repo.name,
                                            profileAlias = selectedAlias
                                        )
                                    }
                                },
                                enabled = selectedRepo != null && selectedAlias.isNotEmpty() && !isLoading,
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = GhSuccessGreen,
                                    disabledContainerColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                                } else {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.VpnKey, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Propagate Keystore Secrets", fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                            // Sub-Section 2: Expandable Form to Save a New Keystore Profile
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showCreateForm = !showCreateForm },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.AddCircleOutline, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Add New Keystore Profile", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                                }
                                Icon(
                                    imageVector = if (showCreateForm) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                )
                            }

                            if (showCreateForm) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedTextField(
                                        value = aliasInput,
                                        onValueChange = { aliasInput = it },
                                        label = { Text("Profile Alias Name (e.g. MyKeystore)") },
                                        singleLine = true,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    OutlinedTextField(
                                        value = keystoreBase64Input,
                                        onValueChange = { keystoreBase64Input = it },
                                        label = { Text("Keystore Base64 String") },
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    OutlinedTextField(
                                        value = keystorePasswordInput,
                                        onValueChange = { keystorePasswordInput = it },
                                        label = { Text("Keystore Password") },
                                        singleLine = true,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    OutlinedTextField(
                                        value = keyAliasInput,
                                        onValueChange = { keyAliasInput = it },
                                        label = { Text("Key Alias") },
                                        singleLine = true,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    OutlinedTextField(
                                        value = keyPasswordInput,
                                        onValueChange = { keyPasswordInput = it },
                                        label = { Text("Key Password") },
                                        singleLine = true,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    Button(
                                        onClick = {
                                            settingsViewModel.saveKeystoreProfile(
                                                alias = aliasInput.trim(),
                                                keystoreBase64 = keystoreBase64Input.trim(),
                                                keystorePassword = keystorePasswordInput.trim(),
                                                keyAlias = keyAliasInput.trim(),
                                                keyPassword = keyPasswordInput.trim()
                                            )
                                            aliasInput = ""
                                            keystoreBase64Input = ""
                                            keystorePasswordInput = ""
                                            keyAliasInput = ""
                                            keyPasswordInput = ""
                                            showCreateForm = false
                                        },
                                        enabled = aliasInput.isNotBlank() && keystoreBase64Input.isNotBlank() && keystorePasswordInput.isNotBlank(),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Save Keystore Profile", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.surface)
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    // Raw URL Downloader Management Card (Collapsible)
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = ButtonDefaults.outlinedButtonBorder(enabled = true),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { isRawDownloaderExpanded = !isRawDownloaderExpanded },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Raw URL Downloader",
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 14.sp
                                )
                                Icon(
                                    imageVector = if (isRawDownloaderExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (isRawDownloaderExpanded) "Minimize" else "Expand",
                                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                )
                            }

                            if (isRawDownloaderExpanded) {
                                Text(
                                    text = "Recursively scan a repository folder, generate raw GitHub paths for all underlying files, and compile them into a numbered index list document.",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                )

                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                                // Select Repository header row with single-file search icon on far right
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Select Repository",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    IconButton(
                                        onClick = {
                                            if (selectedDownloaderRepo == null) {
                                                Toast.makeText(context, "Please select a repository first", Toast.LENGTH_SHORT).show()
                                            } else {
                                                isSingleFileSearchOpen = !isSingleFileSearchOpen
                                                if (!isSingleFileSearchOpen) {
                                                    singleFileSearchQuery = ""
                                                    settingsViewModel.clearFileSearch()
                                                }
                                            }
                                        },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isSingleFileSearchOpen) Icons.Default.Close else Icons.Default.Search,
                                            contentDescription = "Search Single File",
                                            tint = if (selectedDownloaderRepo != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }

                                Box(modifier = Modifier.fillMaxWidth()) {
                                    OutlinedButton(
                                        onClick = { downloaderRepoDropdownExpanded = true },
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = selectedDownloaderRepo?.fullName ?: "Select Target Repository",
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = downloaderRepoDropdownExpanded,
                                        onDismissRequest = {
                                            downloaderRepoDropdownExpanded = false
                                            isDropdownRepoSearchOpen = false
                                            dropdownRepoSearchQuery = ""
                                        },
                                        modifier = Modifier
                                            .background(MaterialTheme.colorScheme.surface)
                                            .fillMaxWidth(0.85f)
                                    ) {
                                        val filteredDropdownRepos = remember(repositories, dropdownRepoSearchQuery) {
                                            val q = dropdownRepoSearchQuery.trim()
                                            if (q.isEmpty()) repositories
                                            else repositories.filter {
                                                it.fullName.contains(q, ignoreCase = true) ||
                                                    it.name.contains(q, ignoreCase = true)
                                            }
                                        }

                                        // Pinned header inside opened dropdown with tiny search icon at upper-right
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Repositories (${filteredDropdownRepos.size})",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                            )
                                            IconButton(
                                                onClick = {
                                                    isDropdownRepoSearchOpen = !isDropdownRepoSearchOpen
                                                    if (!isDropdownRepoSearchOpen) {
                                                        dropdownRepoSearchQuery = ""
                                                    }
                                                },
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (isDropdownRepoSearchOpen) Icons.Default.Close else Icons.Default.Search,
                                                    contentDescription = "Filter Repositories",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }

                                        if (isDropdownRepoSearchOpen) {
                                            OutlinedTextField(
                                                value = dropdownRepoSearchQuery,
                                                onValueChange = { dropdownRepoSearchQuery = it },
                                                placeholder = { Text("Search repo name...", fontSize = 12.sp) },
                                                singleLine = true,
                                                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                                )
                                            )
                                        }

                                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))

                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = 280.dp)
                                                .verticalScroll(rememberScrollState())
                                        ) {
                                            if (filteredDropdownRepos.isEmpty()) {
                                                Text(
                                                    text = "No matching repositories",
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                                    modifier = Modifier.padding(14.dp)
                                                )
                                            } else {
                                                filteredDropdownRepos.forEach { repo ->
                                                    DropdownMenuItem(
                                                        text = { Text(repo.fullName, color = MaterialTheme.colorScheme.onSurface) },
                                                        onClick = {
                                                            selectedDownloaderRepo = repo
                                                            selectedDownloaderDir = ""
                                                            isSingleFileSearchOpen = false
                                                            singleFileSearchQuery = ""
                                                            settingsViewModel.clearFileSearch()
                                                            downloaderRepoDropdownExpanded = false
                                                            isDropdownRepoSearchOpen = false
                                                            dropdownRepoSearchQuery = ""
                                                            val repoOwner = repo.owner?.login?.ifBlank { null }
                                                                ?: repo.fullName.substringBefore('/', "")
                                                            settingsViewModel.fetchDirectoriesForRepository(
                                                                owner = repoOwner,
                                                                repoName = repo.name,
                                                                branch = repo.defaultBranch
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // Single-File Search Box & Results (preserves core folder download unchanged)
                                if (isSingleFileSearchOpen && selectedDownloaderRepo != null) {
                                    val targetRepo = selectedDownloaderRepo!!
                                    val targetOwner = targetRepo.owner?.login?.ifBlank { null }
                                        ?: targetRepo.fullName.substringBefore('/', "")

                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(MaterialTheme.colorScheme.background, RoundedCornerShape(8.dp))
                                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "Search Single File Raw URL",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary
                                        )

                                        OutlinedTextField(
                                            value = singleFileSearchQuery,
                                            onValueChange = { singleFileSearchQuery = it },
                                            placeholder = { Text("e.g. MainActivity.kt, AndroidManifest.xml", fontSize = 12.sp) },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                            keyboardActions = KeyboardActions(
                                                onSearch = {
                                                    settingsViewModel.searchFilesInRepository(
                                                        owner = targetOwner,
                                                        repoName = targetRepo.name,
                                                        branch = targetRepo.defaultBranch,
                                                        query = singleFileSearchQuery
                                                    )
                                                }
                                            ),
                                            trailingIcon = {
                                                IconButton(
                                                    onClick = {
                                                        settingsViewModel.searchFilesInRepository(
                                                            owner = targetOwner,
                                                            repoName = targetRepo.name,
                                                            branch = targetRepo.defaultBranch,
                                                            query = singleFileSearchQuery
                                                        )
                                                    }
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Search,
                                                        contentDescription = "Find File",
                                                        tint = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                            },
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                                unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        )

                                        if (isSearchingFiles) {
                                            LinearProgressIndicator(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(3.dp),
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }

                                        if (searchedFileMatches.isNotEmpty()) {
                                            Text(
                                                text = "${searchedFileMatches.size} file(s) found",
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                                            )

                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = 220.dp)
                                                    .verticalScroll(rememberScrollState()),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                searchedFileMatches.forEach { filePath ->
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp))
                                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = filePath.substringAfterLast('/'),
                                                                fontSize = 12.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = MaterialTheme.colorScheme.onSurface,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = filePath,
                                                                fontSize = 10.sp,
                                                                fontFamily = FontFamily.Monospace,
                                                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = {
                                                                val rawUrl = settingsViewModel.buildRawUrl(
                                                                    owner = targetOwner,
                                                                    repoName = targetRepo.name,
                                                                    branch = targetRepo.defaultBranch,
                                                                    filePath = filePath
                                                                )
                                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                                clipboard.setPrimaryClip(ClipData.newPlainText("Raw URL", rawUrl))
                                                                Toast.makeText(context, "Raw URL copied!", Toast.LENGTH_SHORT).show()
                                                            },
                                                            modifier = Modifier.size(30.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.ContentCopy,
                                                                contentDescription = "Copy Raw URL",
                                                                tint = MaterialTheme.colorScheme.primary,
                                                                modifier = Modifier.size(16.dp)
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = {
                                                                settingsViewModel.downloadSingleRawUrl(
                                                                    owner = targetOwner,
                                                                    repoName = targetRepo.name,
                                                                    branch = targetRepo.defaultBranch,
                                                                    filePath = filePath
                                                                )
                                                            },
                                                            modifier = Modifier.size(30.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Download,
                                                                contentDescription = "Download Raw URL",
                                                                tint = GhSuccessGreen,
                                                                modifier = Modifier.size(17.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Select Folder / Directory Dropdown
                                Text(
                                    text = "Select Folder / Directory",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )

                                Box(modifier = Modifier.fillMaxWidth()) {
                                    OutlinedButton(
                                        onClick = { downloaderDirDropdownExpanded = true },
                                        enabled = selectedDownloaderRepo != null,
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = MaterialTheme.colorScheme.onSurface,
                                            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = if (selectedDownloaderDir.isEmpty()) "root (All Files)" else "/$selectedDownloaderDir",
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = downloaderDirDropdownExpanded,
                                        onDismissRequest = { downloaderDirDropdownExpanded = false },
                                        modifier = Modifier
                                            .background(MaterialTheme.colorScheme.surface)
                                            .fillMaxWidth(0.85f)
                                    ) {
                                        repoDirectories.forEach { dir ->
                                            DropdownMenuItem(
                                                text = { Text(if (dir.isEmpty()) "root" else "/$dir", color = MaterialTheme.colorScheme.onSurface) },
                                                onClick = {
                                                    selectedDownloaderDir = dir
                                                    downloaderDirDropdownExpanded = false
                                                }
                                            )
                                        }
                                    }
                                }

                                // Run Raw URL Downloader Action Button
                                Button(
                                    onClick = {
                                        selectedDownloaderRepo?.let { repo ->
                                            val repoOwner = repo.owner?.login?.ifBlank { null }
                                                ?: repo.fullName.substringBefore('/', "")
                                            settingsViewModel.downloadRawUrlsForDirectory(
                                                owner = repoOwner,
                                                repoName = repo.name,
                                                branch = repo.defaultBranch,
                                                directory = selectedDownloaderDir
                                            )
                                        }
                                    },
                                    enabled = selectedDownloaderRepo != null && !isDownloadingUrls && !isLoading,
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        disabledContainerColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.CloudDownload, contentDescription = null, tint = MaterialTheme.colorScheme.surface, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Download Raw URLs List", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.surface)
                                    }
                                }
                            }
                        }
                    }

                    // Bulk Repository Visibility Manager Card (Multi-select Public <-> Private)
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = ButtonDefaults.outlinedButtonBorder(enabled = true),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { isBulkVisibilityExpanded = !isBulkVisibilityExpanded },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Bulk Repository Visibility",
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 14.sp
                                )
                                Icon(
                                    imageVector = if (isBulkVisibilityExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (isBulkVisibilityExpanded) "Minimize" else "Expand",
                                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                )
                            }

                            if (isBulkVisibilityExpanded) {
                                Text(
                                    text = "Select multiple repositories at once and switch them between Public and Private in one action.",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                )

                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                                val filteredBulkRepos = remember(repositories, bulkRepoFilterQuery) {
                                    val q = bulkRepoFilterQuery.trim()
                                    if (q.isEmpty()) repositories
                                    else repositories.filter {
                                        it.fullName.contains(q, ignoreCase = true) ||
                                            it.name.contains(q, ignoreCase = true)
                                    }
                                }

                                OutlinedTextField(
                                    value = bulkRepoFilterQuery,
                                    onValueChange = { bulkRepoFilterQuery = it },
                                    placeholder = { Text("Filter repositories...", fontSize = 12.sp) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Search,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    trailingIcon = {
                                        if (bulkRepoFilterQuery.isNotEmpty()) {
                                            IconButton(onClick = { bulkRepoFilterQuery = "" }) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "Clear Filter",
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    },
                                    singleLine = true,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${selectedBulkRepoIds.size} selected / ${repositories.size} total",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(
                                            onClick = {
                                                selectedBulkRepoIds = selectedBulkRepoIds + filteredBulkRepos.map { it.id }
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            enabled = filteredBulkRepos.isNotEmpty() && !isUpdatingVisibility
                                        ) {
                                            Text("Select All", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                        }
                                        TextButton(
                                            onClick = { selectedBulkRepoIds = emptySet() },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            enabled = selectedBulkRepoIds.isNotEmpty() && !isUpdatingVisibility
                                        ) {
                                            Text("Clear", fontSize = 12.sp, color = GhErrorRed)
                                        }
                                    }
                                }

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 260.dp)
                                        .background(MaterialTheme.colorScheme.background, RoundedCornerShape(8.dp))
                                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                                        .verticalScroll(rememberScrollState())
                                        .padding(vertical = 4.dp)
                                ) {
                                    if (filteredBulkRepos.isEmpty()) {
                                        Text(
                                            text = "No repositories available",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                            modifier = Modifier.padding(14.dp)
                                        )
                                    } else {
                                        filteredBulkRepos.forEach { repo ->
                                            val isChecked = selectedBulkRepoIds.contains(repo.id)
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable(enabled = !isUpdatingVisibility) {
                                                        selectedBulkRepoIds = if (isChecked) {
                                                            selectedBulkRepoIds - repo.id
                                                        } else {
                                                            selectedBulkRepoIds + repo.id
                                                        }
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Checkbox(
                                                    checked = isChecked,
                                                    onCheckedChange = { checked ->
                                                        selectedBulkRepoIds = if (checked) {
                                                            selectedBulkRepoIds + repo.id
                                                        } else {
                                                            selectedBulkRepoIds - repo.id
                                                        }
                                                    },
                                                    enabled = !isUpdatingVisibility,
                                                    colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary)
                                                )
                                                Text(
                                                    text = repo.name,
                                                    fontSize = 13.sp,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Surface(
                                                    color = if (repo.private) GhErrorRed.copy(alpha = 0.14f) else GhSuccessGreen.copy(alpha = 0.14f),
                                                    shape = RoundedCornerShape(10.dp)
                                                ) {
                                                    Text(
                                                        text = if (repo.private) "Private" else "Public",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = if (repo.private) GhErrorRed else GhSuccessGreen,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                if (isUpdatingVisibility) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        LinearProgressIndicator(
                                            progress = { visibilityProgress.coerceIn(0f, 1f) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(3.dp)),
                                            color = MaterialTheme.colorScheme.primary,
                                            trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                                        )
                                        Text(
                                            text = visibilityProgressStep,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = { pendingBulkVisibilityPrivate = true },
                                        enabled = selectedBulkRepoIds.isNotEmpty() && !isUpdatingVisibility,
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = GhErrorRed),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Make Private", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    }

                                    Button(
                                        onClick = { pendingBulkVisibilityPrivate = false },
                                        enabled = selectedBulkRepoIds.isNotEmpty() && !isUpdatingVisibility,
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = GhSuccessGreen),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Make Public", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }

                3 -> {
                    // GitHub Account & Multi-Session Management Card
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = ButtonDefaults.outlinedButtonBorder(enabled = true),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Text(
                                text = "Signed In Profile",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 14.sp
                            )

                            // Current User Profile Summary Row (Strictly driven by activeAccount)
                            val activeDisplayLogin = activeAccount?.login?.ifBlank { null }
                                ?: currentUser?.login?.ifBlank { null }
                                ?: "Guest User"
                            val activeDisplayName = activeAccount?.name?.ifBlank { null }
                                ?: currentUser?.name?.ifBlank { null }
                                ?: activeDisplayLogin
                            val activeAvatarUrl = activeAccount?.avatarUrl ?: currentUser?.avatarUrl ?: ""

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { showAccountsSheet = true }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (activeAvatarUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = activeAvatarUrl,
                                        contentDescription = activeDisplayLogin,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(50.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(50.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surfaceVariant),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Person,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(14.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = activeDisplayName,
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "@$activeDisplayLogin",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                    )
                                }

                                Icon(
                                    imageVector = Icons.Default.SwapHoriz,
                                    contentDescription = "Switch Account",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                            // Switch / Manage Accounts Row
                            SettingsRow(
                                icon = Icons.Default.ManageAccounts,
                                title = "Switch / Manage Accounts",
                                subtitle = "${accounts.size} account(s) signed in",
                                onClick = { showAccountsSheet = true }
                            )

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                            // Add New Account Action
                            SettingsRow(
                                icon = Icons.Default.PersonAdd,
                                title = "Add Another Account",
                                subtitle = "Sign in to another GitHub account",
                                onClick = {
                                    authViewModel.startAddAccount()
                                }
                            )

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                            // Log Out Row (Current Session)
                            SettingsRow(
                                icon = Icons.AutoMirrored.Filled.ExitToApp,
                                title = "Log Out Current Account",
                                subtitle = "Disconnect @$activeDisplayLogin",
                                iconTint = GhErrorRed,
                                onClick = { showLogoutDialog = true }
                            )
                        }
                    }
                }

                4 -> {
                    // Complete A-to-Z App Guide
                    SettingsHelpContent()
                }

                5 -> {
                    // About & Version Card
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = ButtonDefaults.outlinedButtonBorder(enabled = true),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("About FastGit", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
                            Text("Version 1.0.0 (Build 100)", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 13.sp)
                            Text("Built with Kotlin, Coroutines & Jetpack Compose for Android", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 12.sp)
                        }
                    }

                    // Contact Us Card directly below About FastGit
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = ButtonDefaults.outlinedButtonBorder(enabled = true),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "Support & Feedback",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 14.sp
                            )

                            SettingsRow(
                                icon = Icons.Default.Email,
                                title = "Contact Us",
                                subtitle = "Send a message, feedback, or bug report",
                                onClick = {
                                    settingsViewModel.resetContactState()
                                    showContactUsScreen = true
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    // Confirm Bulk Repository Visibility Change Dialog
    pendingBulkVisibilityPrivate?.let { makePrivate ->
        val selectedRepos = repositories.filter { selectedBulkRepoIds.contains(it.id) }
        val targetLabel = if (makePrivate) "Private" else "Public"
        AlertDialog(
            onDismissRequest = { pendingBulkVisibilityPrivate = null },
            title = {
                Text(
                    text = "Set ${selectedRepos.size} Repo(s) to $targetLabel?",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "This will update the visibility of ${selectedRepos.size} selected repository(ies) to $targetLabel on GitHub.",
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingBulkVisibilityPrivate = null
                        settingsViewModel.bulkUpdateRepositoryVisibility(
                            targetRepos = selectedRepos,
                            makePrivate = makePrivate,
                            onFinished = { selectedBulkRepoIds = emptySet() }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = if (makePrivate) GhErrorRed else GhSuccessGreen)
                ) {
                    Text("Confirm $targetLabel", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingBulkVisibilityPrivate = null }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurface)
                }
            },
            containerColor = MaterialTheme.colorScheme.surface
        )
    }

    // Full-Screen Contact Us Message Screen
    if (showContactUsScreen) {
        ContactUsFullScreenDialog(
            isSending = isSendingContact,
            errorMessage = contactErrorMessage,
            onSend = { name, email, message ->
                settingsViewModel.sendContactMessage(name, email, message)
            },
            onDismiss = {
                showContactUsScreen = false
                settingsViewModel.resetContactState()
            }
        )
    }

    // Official-style Accounts Management Bottom Sheet
    if (showAccountsSheet) {
        AccountsBottomSheet(
            accounts = accounts,
            activeAccount = activeAccount,
            onDismissRequest = { showAccountsSheet = false },
            onSelectAccount = { account ->
                authViewModel.switchAccount(account)
                Toast.makeText(context, "Switched to ${account.login}", Toast.LENGTH_SHORT).show()
                showAccountsSheet = false
            },
            onSignOutAccount = { account ->
                authViewModel.removeAccount(account)
                Toast.makeText(context, "Signed out ${account.login}", Toast.LENGTH_SHORT).show()
                if (!authViewModel.tokenManager.isLoggedIn()) {
                    showAccountsSheet = false
                    onLogout()
                }
            },
            onSignOutAllAccounts = {
                authViewModel.signOutAllAccounts()
                showAccountsSheet = false
                onLogout()
            },
            onAddAccount = {
                showAccountsSheet = false
                authViewModel.startAddAccount()
            }
        )
    }

    if (showLogoutDialog) {
        val currentLogin = activeAccount?.login?.ifBlank { null }
            ?: currentUser?.login?.ifBlank { null }
            ?: "current session"

        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("Log Out", color = MaterialTheme.colorScheme.onSurface) },
            text = { Text("Are you sure you want to log out of @$currentLogin?", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)) },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutDialog = false
                        authViewModel.logout()
                        if (!authViewModel.tokenManager.isLoggedIn()) {
                            onLogout()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GhErrorRed)
                ) {
                    Text("Log Out", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurface)
                }
            },
            containerColor = MaterialTheme.colorScheme.surface
        )
    }

    // Modal Process Loading Overlay Dialog
    if (isDownloadingUrls) {
        AlertDialog(
            onDismissRequest = {},
            title = {
                Text(
                    text = "Raw URL Downloader",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = downloadStep,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            },
            confirmButton = {},
            containerColor = MaterialTheme.colorScheme.surface
        )
    }
}

@Composable
fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(24.dp))
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), fontSize = 12.sp)
        }
    }
}