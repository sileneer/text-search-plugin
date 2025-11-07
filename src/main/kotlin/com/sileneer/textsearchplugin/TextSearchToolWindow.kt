package com.sileneer.plugin

import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onCompletion
import java.awt.BorderLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.Paths
import javax.swing.*

class TextSearchToolWindowFactory : ToolWindowFactory {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val searchPanel = TextSearchPanel()
        val content = ContentFactory.getInstance().createContent(searchPanel, "", false)
        toolWindow.contentManager.addContent(content)
    }
}

class TextSearchPanel : JPanel(BorderLayout()) {
    private val directoryField = JTextField(30)
    private val searchStringField = JTextField(30)
    private val startButton = JButton("Start Search")
    private val cancelButton = JButton("Cancel Search")
    private val resultsModel = DefaultListModel<String>()
    private val resultsList = JList(resultsModel)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var currentSearchJob: Job? = null

    init {
        setupUI()
        setupListeners()
        updateButtonStates()
    }

    private fun setupUI() {
        // Top panel with input fields and buttons
        val topPanel = JPanel(GridBagLayout())
        val gbc = GridBagConstraints().apply {
            insets = Insets(5, 5, 5, 5)
            fill = GridBagConstraints.HORIZONTAL
        }

        // Directory row
        gbc.gridx = 0
        gbc.gridy = 0
        gbc.weightx = 0.0
        topPanel.add(JLabel("Directory:"), gbc)

        gbc.gridx = 1
        gbc.weightx = 1.0
        topPanel.add(directoryField, gbc)

        // Search string row
        gbc.gridx = 0
        gbc.gridy = 1
        gbc.weightx = 0.0
        topPanel.add(JLabel("Search String:"), gbc)

        gbc.gridx = 1
        gbc.weightx = 1.0
        topPanel.add(searchStringField, gbc)

        // Buttons row
        gbc.gridx = 0
        gbc.gridy = 2
        gbc.gridwidth = 2
        gbc.weightx = 0.0
        gbc.fill = GridBagConstraints.NONE
        gbc.anchor = GridBagConstraints.WEST

        val buttonPanel = JPanel()
        buttonPanel.add(startButton)
        buttonPanel.add(cancelButton)
        topPanel.add(buttonPanel, gbc)

        add(topPanel, BorderLayout.NORTH)

        // Results list
        resultsList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        val scrollPane = JScrollPane(resultsList)
        add(scrollPane, BorderLayout.CENTER)
    }

    private fun setupListeners() {
        startButton.addActionListener { startSearch() }
        cancelButton.addActionListener { cancelSearch() }

        // Allow pressing Enter in search field to start search
        searchStringField.addActionListener {
            if (startButton.isEnabled) {
                startSearch()
            }
        }

        // Allow pressing Enter in directory field to start search
        directoryField.addActionListener {
            if (startButton.isEnabled) {
                startSearch()
            }
        }
    }

    private fun updateButtonStates() {
        val isSearching = currentSearchJob?.isActive == true
        startButton.isEnabled = !isSearching
        cancelButton.isEnabled = isSearching
        directoryField.isEnabled = !isSearching
        searchStringField.isEnabled = !isSearching
    }

    private fun startSearch() {
        val directoryPath = directoryField.text.trim()
        val searchString = searchStringField.text

        if (directoryPath.isEmpty()) {
            showError("Please enter a directory path")
            return
        }

        if (searchString.isEmpty()) {
            showError("Please enter a search string")
            return
        }

        val path: Path
        try {
            path = Paths.get(directoryPath)
        } catch (e: InvalidPathException) {
            showError("Invalid directory path: ${e.message}")
            return
        }

        // Clear previous results
        SwingUtilities.invokeLater {
            resultsModel.clear()
        }

        // Start the search
        currentSearchJob = scope.launch {
            try {
                searchForTextOccurrences(searchString, path)
                    .catch { e ->
                        SwingUtilities.invokeLater {
                            showError("Search error: ${e.message}")
                        }
                    }
                    .onCompletion {
                        SwingUtilities.invokeLater {
                            if (it == null) {
                                // Completed successfully
                                resultsModel.addElement("--- Search completed ---")
                            } else if (it is CancellationException) {
                                resultsModel.addElement("--- Search cancelled ---")
                            }
                            updateButtonStates()
                        }
                    }
                    .collect { occurrence ->
                        val relativePath = try {
                            path.relativize(occurrence.file)
                        } catch (e: Exception) {
                            occurrence.file
                        }
                        val result = "$relativePath: ${occurrence.line}:${occurrence.offset}"

                        SwingUtilities.invokeLater {
                            resultsModel.addElement(result)
                            // Auto-scroll to bottom
                            resultsList.ensureIndexIsVisible(resultsModel.size() - 1)
                        }
                    }
            } catch (e: CancellationException) {
                // Expected when cancelled
                throw e
            } catch (e: Exception) {
                SwingUtilities.invokeLater {
                    showError("Unexpected error: ${e.message}")
                }
            }
        }

        updateButtonStates()
    }

    private fun cancelSearch() {
        currentSearchJob?.cancel()
        currentSearchJob = null
        updateButtonStates()
    }

    private fun showError(message: String) {
        JOptionPane.showMessageDialog(
            this,
            message,
            "Error",
            JOptionPane.ERROR_MESSAGE
        )
    }
}
