document.addEventListener('DOMContentLoaded', () => {
    initTabs();
    initLogsModal();
    initPodDetails();
    startStatsPolling();
});

/* --- Tab Navigation --- */
function initTabs() {
    const navItems = document.querySelectorAll('.nav-item');
    const tabPanes = document.querySelectorAll('.tab-pane');
    const pageTitle = document.getElementById('page-title');

    // Simple hash-based router fallback
    const syncTabFromHash = () => {
        const hash = window.location.hash.replace('#', '') || 'overview';
        const targetItem = document.querySelector(`.nav-item[data-tab="${hash}"]`);
        if (targetItem) {
            activateTab(hash, targetItem);
        }
    };

    const activateTab = (tabName, navItem) => {
        // Update active class on nav
        navItems.forEach(item => item.classList.remove('active'));
        navItem.classList.add('active');

        // Update active class on panes
        tabPanes.forEach(pane => pane.classList.remove('active'));
        const activePane = document.getElementById(`tab-${tabName}`);
        if (activePane) {
            activePane.classList.add('active');
        }

        // Update title text
        const label = navItem.querySelector('.nav-label').textContent;
        pageTitle.textContent = label === 'Overview' ? 'Dashboard Overview' : label;
    };

    navItems.forEach(item => {
        item.addEventListener('click', (e) => {
            const tabName = item.getAttribute('data-tab');
            activateTab(tabName, item);
        });
    });

    // Run router on load
    syncTabFromHash();
    window.addEventListener('hashchange', syncTabFromHash);
}

/* --- Logs Terminal Modal --- */
function initLogsModal() {
    const modal = document.getElementById('logs-modal');
    const modalTitle = document.getElementById('logs-modal-title');
    const terminalCode = document.getElementById('logs-terminal-code');
    const copyBtn = document.getElementById('copy-logs-btn');

    // Attach listeners to trigger elements dynamically (including future elements)
    document.addEventListener('click', async (e) => {
        if (e.target && e.target.classList.contains('view-logs-trigger')) {
            const depId = e.target.getAttribute('data-id');
            const depName = e.target.getAttribute('data-name');
            
            // Show modal and loading state
            modal.classList.remove('hide');
            modalTitle.textContent = `Console Output: ${depName}`;
            terminalCode.textContent = 'Fetching logs stream from Kubernetes pods...';

            try {
                const response = await fetch(`/api/deployments/${depId}/logs`);
                if (response.ok) {
                    const data = await response.json();
                    terminalCode.textContent = data.logs;
                } else {
                    terminalCode.textContent = `Error: Failed to fetch logs (Status ${response.status})`;
                }
            } catch (err) {
                terminalCode.textContent = `Network Error: ${err.message}`;
            }
        }
    });

    // Close listeners
    const closeBtns = document.querySelectorAll('#close-logs-modal-btn, #close-logs-modal-btn-2');
    closeBtns.forEach(btn => {
        btn.addEventListener('click', () => {
            modal.classList.add('hide');
        });
    });

    // Hide on click outside card
    modal.addEventListener('click', (e) => {
        if (e.target === modal) {
            modal.classList.add('hide');
        }
    });

    // Copy logs
    copyBtn.addEventListener('click', () => {
        const text = terminalCode.textContent;
        navigator.clipboard.writeText(text).then(() => {
            const originalText = copyBtn.textContent;
            copyBtn.textContent = 'Copied!';
            copyBtn.style.borderColor = 'var(--success)';
            copyBtn.style.color = '#34d399';
            setTimeout(() => {
                copyBtn.textContent = originalText;
                copyBtn.style.borderColor = 'var(--border-color)';
                copyBtn.style.color = 'var(--text-primary)';
            }, 2000);
        }).catch(err => {
            console.error('Failed to copy text: ', err);
        });
    });
}

/* --- Kubernetes Pod Details Drawer --- */
function initPodDetails() {
    const container = document.getElementById('pod-details-container');
    const title = document.getElementById('pod-details-title');
    const tbody = document.getElementById('pods-details-tbody');
    const closeBtn = document.getElementById('close-pods-btn');

    document.addEventListener('click', async (e) => {
        if (e.target && e.target.classList.contains('view-pods-btn')) {
            const depId = e.target.getAttribute('data-id');
            const depName = e.target.getAttribute('data-name');

            // Set loading state
            tbody.innerHTML = '<tr><td colspan="7" class="text-center">Loading pod metrics...</td></tr>';
            title.textContent = `Pods status for ${depName}`;
            container.classList.remove('hide');
            container.scrollIntoView({ behavior: 'smooth', block: 'nearest' });

            try {
                const response = await fetch(`/api/pods/deployment/${depId}`);
                if (response.ok) {
                    const pods = await response.json();
                    renderPodsTable(pods);
                } else {
                    tbody.innerHTML = `<tr><td colspan="7" class="text-danger">Failed to load pods (Status ${response.status})</td></tr>`;
                }
            } catch (err) {
                tbody.innerHTML = `<tr><td colspan="7" class="text-danger">Network Error: ${err.message}</td></tr>`;
            }
        }
    });

    closeBtn.addEventListener('click', () => {
        container.classList.add('hide');
    });

    function renderPodsTable(pods) {
        if (!pods || pods.length === 0) {
            tbody.innerHTML = '<tr><td colspan="7" class="text-center">No pods associated with this deployment.</td></tr>';
            return;
        }

        tbody.innerHTML = pods.map(pod => {
            let statusClass = 'status-success';
            if (pod.status === 'PENDING' || pod.status === 'COMPLETED') {
                statusClass = 'status-info';
            } else if (pod.status.includes('BACK_OFF') || pod.status.includes('FAIL') || pod.status === 'ERROR') {
                statusClass = 'status-danger';
            }

            return `
                <tr>
                    <td class="bold">${pod.name}</td>
                    <td><code>${pod.namespace}</code></td>
                    <td>${pod.node}</td>
                    <td>${pod.restartCount}</td>
                    <td>
                        <span class="status-tag ${statusClass}">
                            ${pod.status === 'PENDING' ? '<span class="pulsing-dot"></span>' : ''}
                            ${pod.status}
                        </span>
                    </td>
                    <td>${pod.cpuUsage ? pod.cpuUsage + '%' : '0%'}</td>
                    <td>${pod.memoryUsage ? pod.memoryUsage + ' MB' : '0 MB'}</td>
                </tr>
            `;
        }).join('');
    }
}

/* --- Resolve Alerts (Global Helper) --- */
async function resolveAlert(alertId, btnElement) {
    if (!confirm('Are you sure you want to resolve this alert?')) {
        return;
    }

    try {
        const response = await fetch(`/api/alerts/${alertId}/resolve`, {
            method: 'POST',
            headers: {
                'Content-Type': 'application/json'
            }
        });

        if (response.ok) {
            // Find all alert card instances in DOM and remove them with transition
            const alertCards = document.querySelectorAll(`[data-alert-id="${alertId}"]`);
            alertCards.forEach(card => {
                card.style.transition = 'opacity 0.4s ease, transform 0.4s ease';
                card.style.opacity = '0';
                card.style.transform = 'scale(0.9)';
                setTimeout(() => {
                    card.remove();
                    checkEmptyStates();
                }, 4000); // match timeout with visual transition buffer or keep small
                card.remove(); // Direct removal for clean state
            });
            
            // Wait, we can directly update badge count
            updateAlertBadge(-1);
            checkEmptyStates();
        } else {
            alert('Failed to resolve alert. Please try again.');
        }
    } catch (err) {
        console.error('Network error resolving alert:', err);
    }
}

function updateAlertBadge(delta) {
    const badges = document.querySelectorAll('.alert-count-badge');
    badges.forEach(badge => {
        let count = parseInt(badge.textContent) + delta;
        if (count <= 0) {
            badge.remove();
        } else {
            badge.textContent = count;
        }
    });
}

function checkEmptyStates() {
    // Check overview alert list
    const overviewList = document.getElementById('overview-alerts-list');
    if (overviewList && overviewList.querySelectorAll('.alert-card-compact').length === 0) {
        overviewList.innerHTML = `
            <div class="empty-state">
                <span class="empty-icon">✅</span>
                <p>No active alerts. Systems operational!</p>
            </div>
        `;
    }

    // Check full alert list
    const fullList = document.getElementById('alerts-full-list');
    if (fullList && fullList.querySelectorAll('.alert-card-full').length === 0) {
        fullList.innerHTML = `
            <div class="empty-state">
                <span class="empty-icon">✅</span>
                <h3>All Systems Nominal</h3>
                <p>No active anomalies detected in clusters or builds.</p>
            </div>
        `;
    }
}

/* --- Real-time Metrics Polling --- */
function startStatsPolling() {
    // Poll stats every 10 seconds
    setInterval(async () => {
        try {
            const response = await fetch('/api/stats');
            if (response.ok) {
                const stats = await response.json();
                updateDashboardStats(stats);
            }
        } catch (err) {
            console.warn('Error polling dashboard stats:', err);
        }
    }, 10000);
}

function updateDashboardStats(stats) {
    const successRateEl = document.getElementById('stat-success-rate');
    const progressBarEl = document.getElementById('stat-progress-bar');
    const successBuildsEl = document.getElementById('stat-success-builds');
    const failedBuildsEl = document.getElementById('stat-failed-builds');
    const runningBuildsEl = document.getElementById('stat-running-builds');
    const runningPodsEl = document.getElementById('stat-running-pods');
    const failedPodsEl = document.getElementById('stat-failed-pods');
    const totalImagesEl = document.getElementById('stat-total-images');

    if (successRateEl) successRateEl.textContent = `${stats.successRate}%`;
    if (progressBarEl) progressBarEl.style.width = `${stats.successRate}%`;
    if (successBuildsEl) successBuildsEl.textContent = stats.successBuilds;
    if (failedBuildsEl) failedBuildsEl.textContent = stats.failedBuilds;
    if (runningBuildsEl) runningBuildsEl.textContent = stats.runningBuilds;
    if (runningPodsEl) runningPodsEl.textContent = stats.runningPods;
    if (failedPodsEl) failedPodsEl.textContent = stats.failedPods;
    if (totalImagesEl) totalImagesEl.textContent = stats.totalImages;
}
