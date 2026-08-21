/* =============================================================================
 * DevOps Pipeline Dashboard — browser side
 * Everything on screen comes from /api/overview, polled on an interval the user
 * controls. Charts are hand-drawn SVG, so the page has no external dependency
 * and works in an air-gapped cluster.
 * ========================================================================== */

(function () {
    "use strict";

    var state = {
        namespace: document.body.dataset.defaultNamespace || "",
        namespacePinned: false,
        refreshMs: 10000,
        timer: null,
        data: null,
        logText: "",
        logName: "logs.txt",
        isAdmin: (document.body.dataset.userRole || "") === "ROLE_ADMIN",
        // live log tail
        logPod: null,       // { name, namespace } currently open, null for deployment logs
        logStream: null,    // EventSource while following
        // connections
        connections: [],
        connectionsKey: "",  // lets a poll skip rebuilding an unchanged list
        connectionBusy: false,
        editing: null        // { id, type } while an existing connection is being edited
    };

    /* How many lines the viewer keeps while following, so a chatty pod cannot
     * grow the page until the tab runs out of memory. Above the largest tail
     * option, so choosing that tail does not start evicting immediately. */
    var MAX_LOG_LINES = 8000;

    var TITLES = {
        overview: ["Overview", "Build, cluster and registry state in one place"],
        pipelines: ["Pipelines", "Jenkins build history for the configured jobs"],
        workloads: ["Workloads", "Deployments and pods in the selected namespace"],
        nodes: ["Nodes", "Cluster capacity and per-node usage"],
        images: ["Images", "Tags published to the container registry"],
        alerts: ["Alerts", "Conditions detected in the cluster and in builds"],
        events: ["Events", "Recent Kubernetes events, newest first"],
        connections: ["Connections", "Point the dashboard at your own cluster, Jenkins and registry"]
    };

    /* ---------------------------------------------------------------- utils */

    function $(selector, scope) {
        return (scope || document).querySelector(selector);
    }

    function $$(selector, scope) {
        return Array.prototype.slice.call((scope || document).querySelectorAll(selector));
    }

    function el(tag, className, text) {
        var node = document.createElement(tag);
        if (className) {
            node.className = className;
        }
        if (text !== undefined && text !== null) {
            node.textContent = String(text);
        }
        return node;
    }

    function escapeHtml(value) {
        return String(value === null || value === undefined ? "" : value)
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;");
    }

    function formatDuration(seconds) {
        var total = Math.max(0, Math.round(Number(seconds) || 0));
        if (total < 60) {
            return total + "s";
        }
        var minutes = Math.floor(total / 60);
        var rest = total % 60;
        if (minutes < 60) {
            return minutes + "m " + rest + "s";
        }
        return Math.floor(minutes / 60) + "h " + (minutes % 60) + "m";
    }

    function formatTime(value) {
        if (!value) {
            return "—";
        }
        var date = new Date(value);
        if (isNaN(date.getTime())) {
            return String(value);
        }
        return date.toLocaleString(undefined, {
            month: "short", day: "2-digit", hour: "2-digit", minute: "2-digit", second: "2-digit"
        });
    }

    function relativeTime(value) {
        if (!value) {
            return "";
        }
        var then = new Date(value).getTime();
        if (isNaN(then)) {
            return "";
        }
        var diff = Math.round((Date.now() - then) / 1000);
        if (diff < 60) {
            return diff + "s ago";
        }
        if (diff < 3600) {
            return Math.round(diff / 60) + "m ago";
        }
        if (diff < 86400) {
            return Math.round(diff / 3600) + "h ago";
        }
        return Math.round(diff / 86400) + "d ago";
    }

    function statusTone(status) {
        var value = String(status || "").toUpperCase();
        if (["SUCCESS", "RUNNING", "READY", "ACTIVE", "SUCCEEDED", "COMPLETED"].indexOf(value) >= 0) {
            return "good";
        }
        if (["ROLLING_UPDATE", "PENDING", "CONTAINERCREATING", "SCALED_DOWN", "UNSTABLE", "PODINITIALIZING"].indexOf(value) >= 0) {
            return "warning";
        }
        if (["ABORTED", "NOTREADY", "TERMINATING"].indexOf(value) >= 0) {
            return "serious";
        }
        if (value === "") {
            return "neutral";
        }
        if (["FAILURE", "FAILED", "DEGRADED", "ERROR"].indexOf(value) >= 0 || value.indexOf("BACKOFF") >= 0
            || value.indexOf("OOM") >= 0 || value.indexOf("ERRIMAGE") >= 0 || value.indexOf("EVICTED") >= 0) {
            return "critical";
        }
        return "neutral";
    }

    function tag(status, live) {
        var tone = statusTone(status);
        var node = el("span", "tag tag-" + tone + (live ? " is-live" : ""), String(status || "unknown"));
        return node;
    }

    function cssVar(name) {
        return getComputedStyle(document.documentElement).getPropertyValue(name).trim();
    }

    /* ------------------------------------------------------------ transport */

    function apiGet(path) {
        return fetch(path, { headers: { Accept: "application/json" }, credentials: "same-origin" })
            .then(function (response) {
                if (!response.ok) {
                    throw new Error("Request failed with status " + response.status);
                }
                return response.json();
            });
    }

    function csrfHeaders(base) {
        var headers = base || { Accept: "application/json" };
        var token = $('meta[name="_csrf"]');
        var header = $('meta[name="_csrf_header"]');
        if (token && header && token.content && header.content) {
            headers[header.content] = token.content;
        }
        return headers;
    }

    /**
     * Sends a state-changing request. A JSON body is optional, and a FormData
     * body is passed through untouched so the browser sets the multipart
     * boundary itself.
     */
    function apiSend(method, path, body) {
        var headers = csrfHeaders();
        var options = { method: method, headers: headers, credentials: "same-origin" };
        if (body instanceof FormData) {
            options.body = body;
        } else if (body !== undefined && body !== null) {
            headers["Content-Type"] = "application/json";
            options.body = JSON.stringify(body);
        }
        return fetch(path, options).then(function (response) {
            return response.json().catch(function () {
                return { success: response.ok };
            }).then(function (body) {
                var data = body || {};
                if (!response.ok) {
                    throw new Error(data.error || data.message
                        || ("Request failed with status " + response.status));
                }
                return data;
            });
        });
    }

    function apiPost(path, body) {
        return apiSend("POST", path, body);
    }

    function apiPut(path, body) {
        return apiSend("PUT", path, body);
    }

    function apiDelete(path) {
        return apiSend("DELETE", path);
    }

    /* --------------------------------------------------------------- toasts */

    function toast(message, isError) {
        var host = $("#toasts");
        var node = el("div", "toast" + (isError ? " is-error" : ""));
        node.appendChild(el("span", "bar-mark"));
        node.appendChild(el("span", null, message));
        host.appendChild(node);
        setTimeout(function () {
            node.style.opacity = "0";
            setTimeout(function () {
                if (node.parentNode) {
                    node.parentNode.removeChild(node);
                }
            }, 250);
        }, 3600);
    }

    /* -------------------------------------------------------------- tooltip */

    var tooltip = null;

    function showTooltip(event, title, lines) {
        if (!tooltip) {
            tooltip = $("#tooltip");
        }
        tooltip.innerHTML = "<strong>" + escapeHtml(title) + "</strong>"
            + lines.map(function (line) {
                return "<span>" + escapeHtml(line) + "</span>";
            }).join("<br>");
        tooltip.hidden = false;
        moveTooltip(event);
    }

    function moveTooltip(event) {
        if (!tooltip || tooltip.hidden) {
            return;
        }
        var pad = 14;
        var rect = tooltip.getBoundingClientRect();
        var x = Math.min(event.clientX + pad, window.innerWidth - rect.width - 8);
        var y = Math.max(8, event.clientY - rect.height - pad);
        tooltip.style.left = x + "px";
        tooltip.style.top = y + "px";
    }

    function hideTooltip() {
        if (tooltip) {
            tooltip.hidden = true;
        }
    }

    /* ---------------------------------------------------------------- charts */

    var SVG_NS = "http://www.w3.org/2000/svg";

    function svgEl(name, attrs) {
        var node = document.createElementNS(SVG_NS, name);
        Object.keys(attrs || {}).forEach(function (key) {
            node.setAttribute(key, attrs[key]);
        });
        return node;
    }

    /**
     * Single-metric radial gauge: a hero number with a thin arc behind it.
     */
    function renderGauge(host, percent, caption) {
        host.innerHTML = "";
        var size = 168;
        var stroke = 12;
        var radius = (size - stroke) / 2 - 4;
        var circumference = 2 * Math.PI * radius;
        var value = Math.max(0, Math.min(100, Number(percent) || 0));
        var tone = value >= 90 ? "--good" : (value >= 70 ? "--warning" : "--critical");

        var svg = svgEl("svg", { viewBox: "0 0 " + size + " " + (size * 0.66), role: "img" });
        svg.setAttribute("aria-label", caption + ": " + value + "%");

        var cx = size / 2;
        var cy = size / 2 - 6;

        var track = svgEl("circle", {
            cx: cx, cy: cy, r: radius, fill: "none",
            stroke: cssVar("--surface-3"), "stroke-width": stroke, "stroke-linecap": "round",
            "stroke-dasharray": (circumference * 0.5) + " " + circumference,
            transform: "rotate(180 " + cx + " " + cy + ")"
        });
        svg.appendChild(track);

        var arc = svgEl("circle", {
            cx: cx, cy: cy, r: radius, fill: "none",
            stroke: cssVar(tone), "stroke-width": stroke, "stroke-linecap": "round",
            "stroke-dasharray": (circumference * 0.5 * (value / 100)) + " " + circumference,
            transform: "rotate(180 " + cx + " " + cy + ")"
        });
        svg.appendChild(arc);

        var number = svgEl("text", { x: cx, y: cy - 2, "text-anchor": "middle", class: "gauge-value" });
        number.textContent = value.toFixed(1) + "%";
        svg.appendChild(number);

        var label = svgEl("text", { x: cx, y: cy + 16, "text-anchor": "middle", class: "gauge-caption" });
        label.textContent = caption;
        svg.appendChild(label);

        host.appendChild(svg);
    }

    /**
     * Horizontal stacked bar with a 2px surface gap between segments.
     * Every segment is also listed in the legend with its count, so the colour
     * is never the only thing carrying meaning.
     */
    function renderStackBar(host, segments) {
        host.innerHTML = "";
        var total = segments.reduce(function (sum, segment) {
            return sum + segment.value;
        }, 0);
        var width = 300;
        var height = 14;
        var svg = svgEl("svg", { viewBox: "0 0 " + width + " " + height, preserveAspectRatio: "none" });

        if (total === 0) {
            svg.appendChild(svgEl("rect", {
                x: 0, y: 0, width: width, height: height, rx: 7, fill: cssVar("--surface-3")
            }));
            host.appendChild(svg);
            return;
        }

        var x = 0;
        segments.forEach(function (segment, index) {
            if (segment.value <= 0) {
                return;
            }
            var w = Math.max(2, (segment.value / total) * width - (index === segments.length - 1 ? 0 : 2));
            var rect = svgEl("rect", {
                x: x, y: 0, width: w, height: height, rx: 4, fill: cssVar(segment.colorVar)
            });
            rect.addEventListener("mousemove", function (event) {
                showTooltip(event, segment.label, [segment.value + " of " + total + " pods"]);
            });
            rect.addEventListener("mouseleave", hideTooltip);
            svg.appendChild(rect);
            x += w + 2;
        });
        host.appendChild(svg);
    }

    /**
     * Build duration bars, coloured by build result.
     */
    function renderBuildChart(host, builds) {
        host.innerHTML = "";
        if (!builds.length) {
            host.appendChild(el("p", "empty", "No builds to show yet. Point JENKINS_URL at a Jenkins instance."));
            return;
        }

        var data = builds.slice(0, 18).reverse();
        var width = 720;
        var height = 220;
        var padding = { top: 16, right: 12, bottom: 30, left: 44 };
        var plotWidth = width - padding.left - padding.right;
        var plotHeight = height - padding.top - padding.bottom;
        var maxDuration = Math.max.apply(null, data.map(function (build) {
            return Number(build.duration) || 0;
        }).concat([10]));

        var svg = svgEl("svg", { viewBox: "0 0 " + width + " " + height, role: "img" });
        svg.setAttribute("aria-label", "Duration of the last " + data.length + " builds");

        for (var step = 0; step <= 4; step++) {
            var y = padding.top + (plotHeight / 4) * step;
            svg.appendChild(svgEl("line", {
                x1: padding.left, x2: width - padding.right, y1: y, y2: y, class: "grid-line"
            }));
            var gridLabel = svgEl("text", {
                x: padding.left - 8, y: y + 3, "text-anchor": "end", class: "axis-label"
            });
            gridLabel.textContent = formatDuration(maxDuration * (1 - step / 4));
            svg.appendChild(gridLabel);
        }

        var slot = plotWidth / data.length;
        var barWidth = Math.max(6, Math.min(34, slot - 8));

        data.forEach(function (build, index) {
            var tone = statusTone(build.status);
            var colorVar = tone === "good" ? "--good" : (tone === "critical" ? "--critical" : "--warning");
            var value = Number(build.duration) || 0;
            var barHeight = Math.max(3, (value / maxDuration) * plotHeight);
            var x = padding.left + slot * index + (slot - barWidth) / 2;
            var y = padding.top + plotHeight - barHeight;

            var rect = svgEl("rect", {
                x: x, y: y, width: barWidth, height: barHeight, rx: 4, class: "bar",
                fill: cssVar(colorVar)
            });
            rect.addEventListener("mousemove", function (event) {
                showTooltip(event, "#" + build.buildNumber + " · " + build.pipelineName, [
                    "Status: " + build.status,
                    "Duration: " + formatDuration(build.duration),
                    "Branch: " + (build.branch || "—"),
                    formatTime(build.timestamp)
                ]);
            });
            rect.addEventListener("mouseleave", hideTooltip);
            svg.appendChild(rect);

            if (index % Math.ceil(data.length / 9) === 0) {
                var label = svgEl("text", {
                    x: x + barWidth / 2, y: height - 10, "text-anchor": "middle", class: "axis-label"
                });
                label.textContent = "#" + build.buildNumber;
                svg.appendChild(label);
            }
        });

        svg.appendChild(svgEl("line", {
            x1: padding.left, x2: width - padding.right,
            y1: padding.top + plotHeight, y2: padding.top + plotHeight, class: "grid-line"
        }));

        host.appendChild(svg);
    }

    function renderLegend(host, entries) {
        host.innerHTML = "";
        entries.forEach(function (entry) {
            var item = el("li");
            var swatch = el("span", "swatch");
            swatch.style.background = cssVar(entry.colorVar);
            item.appendChild(swatch);
            item.appendChild(el("span", null, entry.label));
            if (entry.value !== undefined) {
                item.appendChild(el("span", "legend-value", entry.value));
            }
            host.appendChild(item);
        });
    }

    /* ---------------------------------------------------------------- render */

    function render(data) {
        state.data = data;
        renderStatusBar(data);
        renderKpis(data);
        renderBuildChart($("#chart-builds"), data.pipelines || []);
        renderLegend($("#legend-build-status"), [
            { label: "Success", colorVar: "--good" },
            { label: "Failed", colorVar: "--critical" },
            { label: "Running or unstable", colorVar: "--warning" }
        ]);
        renderDeploymentsTable(data.deployments || []);
        renderDeployCards(data.deployments || []);
        renderPipelinesTable(data.pipelines || []);
        renderPodsTable(data.pods || []);
        renderNodes(data.nodes || []);
        renderImages(data.images || []);
        renderAlerts(data.alerts || []);
        renderEvents(data.events || []);
        renderNamespaces(data.cluster || {});
        renderConnections(data);
    }

    function renderStatusBar(data) {
        var host = $("#statusbar");
        host.innerHTML = "";
        (data.sources || []).forEach(function (source) {
            var chip = el("span", "source-chip " + (source.connected ? "is-up" : "is-down"));
            chip.appendChild(el("span", "dot"));
            chip.appendChild(el("strong", null, source.name));
            chip.appendChild(el("span", "detail", source.detail || (source.connected ? "connected" : "not connected")));
            host.appendChild(chip);
        });

        var updated = el("span", "source-chip");
        updated.appendChild(el("strong", null, "Updated"));
        updated.appendChild(el("span", "detail", formatTime(data.generatedAt)));
        host.appendChild(updated);

        $("#demo-badge").hidden = !data.demo;
    }

    function renderKpis(data) {
        var stats = data.stats || {};
        var cluster = data.cluster || {};

        renderGauge($("#gauge-success"), stats.successRate || 0, "of completed builds passed");
        renderLegend($("#legend-builds"), [
            { label: "Success", colorVar: "--good", value: stats.successBuilds || 0 },
            { label: "Failed", colorVar: "--critical", value: stats.failedBuilds || 0 },
            { label: "Running", colorVar: "--warning", value: stats.runningBuilds || 0 }
        ]);
        $("#kpi-build-window").textContent = (stats.totalPipelines || 0) + " builds tracked";

        renderStackBar($("#stack-pods"), [
            { label: "Running", value: stats.runningPods || 0, colorVar: "--good" },
            { label: "Pending", value: stats.pendingPods || 0, colorVar: "--warning" },
            { label: "Failing", value: stats.failedPods || 0, colorVar: "--critical" }
        ]);
        renderLegend($("#legend-pods"), [
            { label: "Running", colorVar: "--good", value: stats.runningPods || 0 },
            { label: "Pending", colorVar: "--warning", value: stats.pendingPods || 0 },
            { label: "Failing", colorVar: "--critical", value: stats.failedPods || 0 }
        ]);
        $("#kpi-pod-total").textContent = (stats.totalPods || 0) + " pods";

        $("#fact-nodes").textContent = (cluster.readyNodes || 0) + "/" + (cluster.nodeCount || 0);
        $("#fact-deployments").textContent = stats.totalDeployments || 0;
        $("#fact-restarts").textContent = stats.totalRestarts || 0;
        $("#fact-version").textContent = cluster.version || "—";
        $("#kpi-cluster-mode").textContent = cluster.connected
            ? (cluster.mode || "").toLowerCase().replace("_", " ")
            : "not connected";

        $("#fact-images").textContent = stats.totalImages || 0;
        $("#fact-avg-build").textContent = formatDuration(stats.averageBuildSeconds || 0);
        $("#fact-cpu").textContent = (stats.cpuMillis || 0) + "m";
        $("#fact-memory").textContent = (stats.memoryMi || 0) + "Mi";
        $("#kpi-registry-hint").textContent = cluster.metricsAvailable ? "metrics-server active" : "metrics-server not found";
    }

    function fillTable(table, rows, emptyMessage, columns) {
        var tbody = $("tbody", table);
        tbody.innerHTML = "";
        if (!rows.length) {
            var tr = el("tr");
            var td = el("td", "empty", emptyMessage);
            td.colSpan = columns;
            tr.appendChild(td);
            tbody.appendChild(tr);
            return null;
        }
        return tbody;
    }

    function meterCell(ready, desired) {
        var wrap = el("div", "meter");
        var track = el("div", "meter-track");
        var fill = el("div", "meter-fill");
        var ratio = desired > 0 ? ready / desired : 0;
        fill.style.width = Math.round(ratio * 100) + "%";
        if (ratio < 1) {
            fill.classList.add(ratio === 0 ? "is-critical" : "is-warning");
        }
        track.appendChild(fill);
        wrap.appendChild(track);
        wrap.appendChild(el("span", "meter-value", ready + " / " + desired));
        return wrap;
    }

    function usageCell(value, unit, ratio, seriesTone) {
        var wrap = el("div", "meter");
        var track = el("div", "meter-track");
        var fill = el("div", "meter-fill " + (seriesTone || "is-series"));
        fill.style.width = Math.max(2, Math.min(100, Math.round(ratio * 100))) + "%";
        track.appendChild(fill);
        wrap.appendChild(track);
        wrap.appendChild(el("span", "meter-value", value + unit));
        return wrap;
    }

    function renderDeploymentsTable(deployments) {
        var table = $("#overview-deployments");
        var tbody = fillTable(table, deployments, "No deployments found in this namespace.", 6);
        if (!tbody) {
            return;
        }
        deployments.forEach(function (deployment) {
            var tr = el("tr");

            var nameCell = el("td");
            var name = el("div", "name-cell");
            var dot = el("span", "dot-mark");
            dot.style.background = cssVar(statusTone(deployment.status) === "good" ? "--good"
                : statusTone(deployment.status) === "critical" ? "--critical" : "--warning");
            name.appendChild(dot);
            name.appendChild(el("span", null, deployment.application));
            nameCell.appendChild(name);
            tr.appendChild(nameCell);

            tr.appendChild(el("td", "muted", deployment.namespace));

            var replicaCell = el("td");
            replicaCell.appendChild(meterCell(deployment.availableReplicas || 0, deployment.replicas || 0));
            tr.appendChild(replicaCell);

            var statusCell = el("td");
            statusCell.appendChild(tag(deployment.status, deployment.status === "ROLLING_UPDATE"));
            tr.appendChild(statusCell);

            var versionCell = el("td");
            var code = el("code", "mono", deployment.version);
            versionCell.appendChild(code);
            tr.appendChild(versionCell);

            var actionCell = el("td", "right");
            var button = el("button", "btn btn-sm btn-ghost", "View");
            button.addEventListener("click", function () {
                openDeploymentLogs(deployment);
            });
            actionCell.appendChild(button);
            tr.appendChild(actionCell);

            tbody.appendChild(tr);
        });
    }

    function renderDeployCards(deployments) {
        var host = $("#deploy-grid");
        host.innerHTML = "";
        if (!deployments.length) {
            host.appendChild(el("p", "empty", "No deployments in this namespace."));
            return;
        }
        deployments.forEach(function (deployment) {
            var card = el("div", "mini-card");

            var head = el("div", "mini-head");
            var titleWrap = el("div");
            titleWrap.appendChild(el("h3", null, deployment.application));
            titleWrap.appendChild(el("p", null, "namespace " + deployment.namespace + " · tag " + deployment.version));
            head.appendChild(titleWrap);
            head.appendChild(tag(deployment.status, deployment.status === "ROLLING_UPDATE"));
            card.appendChild(head);

            card.appendChild(meterCell(deployment.availableReplicas || 0, deployment.replicas || 0));

            var actions = el("div", "mini-actions");
            var podsBtn = el("button", "btn btn-sm", "Pods");
            podsBtn.addEventListener("click", function () {
                filterPodsByDeployment(deployment);
            });
            var logsBtn = el("button", "btn btn-sm btn-ghost", "Logs");
            logsBtn.addEventListener("click", function () {
                openDeploymentLogs(deployment);
            });
            actions.appendChild(podsBtn);
            actions.appendChild(logsBtn);
            card.appendChild(actions);

            host.appendChild(card);
        });
    }

    function renderPipelinesTable(pipelines) {
        var table = $("#pipelines-table");
        var tbody = fillTable(table, pipelines, "No builds available. Configure JENKINS_URL and JENKINS_JOB.", 7);
        if (!tbody) {
            return;
        }
        pipelines.forEach(function (build) {
            var tr = el("tr");
            var buildCell = el("td");
            buildCell.appendChild(el("code", "mono", "#" + build.buildNumber));
            tr.appendChild(buildCell);
            tr.appendChild(el("td", null, build.pipelineName));
            tr.appendChild(el("td", "muted", build.branch || "—"));

            var statusCell = el("td");
            statusCell.appendChild(tag(build.status, String(build.status).toUpperCase() === "RUNNING"));
            tr.appendChild(statusCell);

            tr.appendChild(el("td", null, formatDuration(build.duration)));
            tr.appendChild(el("td", "muted", build.triggeredBy || "—"));
            tr.appendChild(el("td", "muted", formatTime(build.timestamp)));
            tbody.appendChild(tr);
        });
    }

    function renderPodsTable(pods) {
        var table = $("#pods-table");
        var tbody = fillTable(table, pods, "No pods found in this namespace.", 7);
        if (!tbody) {
            return;
        }
        var maxCpu = Math.max.apply(null, pods.map(function (pod) {
            return pod.cpuUsage || 0;
        }).concat([100]));
        var maxMemory = Math.max.apply(null, pods.map(function (pod) {
            return pod.memoryUsage || 0;
        }).concat([256]));

        pods.forEach(function (pod) {
            var tr = el("tr");
            tr.dataset.deploymentId = pod.deploymentId === null || pod.deploymentId === undefined ? "" : pod.deploymentId;

            var nameCell = el("td");
            var name = el("div", "name-cell");
            var dot = el("span", "dot-mark");
            var tone = statusTone(pod.status);
            dot.style.background = cssVar(tone === "good" ? "--good" : tone === "critical" ? "--critical" : "--warning");
            name.appendChild(dot);
            name.appendChild(el("span", null, pod.name));
            nameCell.appendChild(name);
            tr.appendChild(nameCell);

            tr.appendChild(el("td", "muted", pod.node || "—"));

            var statusCell = el("td");
            statusCell.appendChild(tag(pod.status));
            tr.appendChild(statusCell);

            tr.appendChild(el("td", (pod.restartCount || 0) > 2 ? "" : "muted", pod.restartCount || 0));

            var cpuCell = el("td");
            cpuCell.appendChild(usageCell(pod.cpuUsage || 0, "m", (pod.cpuUsage || 0) / maxCpu));
            tr.appendChild(cpuCell);

            var memoryCell = el("td");
            memoryCell.appendChild(usageCell(pod.memoryUsage || 0, "Mi", (pod.memoryUsage || 0) / maxMemory));
            tr.appendChild(memoryCell);

            var actionCell = el("td", "right");
            var button = el("button", "btn btn-sm btn-ghost", "Logs");
            button.addEventListener("click", function () {
                openPodLogs(pod);
            });
            actionCell.appendChild(button);
            tr.appendChild(actionCell);

            tbody.appendChild(tr);
        });
    }

    function renderNodes(nodes) {
        var host = $("#node-grid");
        host.innerHTML = "";
        if (!nodes.length) {
            host.appendChild(el("p", "empty", "Node data needs a cluster connection with permission to list nodes."));
            return;
        }
        nodes.forEach(function (node) {
            var card = el("div", "mini-card");
            var head = el("div", "mini-head");
            var titleWrap = el("div");
            titleWrap.appendChild(el("h3", null, node.name));
            titleWrap.appendChild(el("p", null, node.role + " · " + (node.kubeletVersion || "")));
            head.appendChild(titleWrap);
            head.appendChild(tag(node.status));
            card.appendChild(head);

            var cpuRatio = node.cpuCapacityMillis ? node.cpuUsageMillis / node.cpuCapacityMillis : 0;
            var memoryRatio = node.memoryCapacityMi ? node.memoryUsageMi / node.memoryCapacityMi : 0;

            var cpuRow = el("div");
            cpuRow.appendChild(el("span", "hint", "CPU"));
            cpuRow.appendChild(usageCell(
                Math.round(node.cpuUsageMillis) + " / " + Math.round(node.cpuCapacityMillis), "m",
                cpuRatio, cpuRatio > 0.85 ? "is-critical" : cpuRatio > 0.65 ? "is-warning" : "is-series"));
            card.appendChild(cpuRow);

            var memoryRow = el("div");
            memoryRow.appendChild(el("span", "hint", "Memory"));
            memoryRow.appendChild(usageCell(
                Math.round(node.memoryUsageMi) + " / " + Math.round(node.memoryCapacityMi), "Mi",
                memoryRatio, memoryRatio > 0.85 ? "is-critical" : memoryRatio > 0.65 ? "is-warning" : "is-series"));
            card.appendChild(memoryRow);

            if (node.osImage) {
                card.appendChild(el("p", "hint", node.osImage));
            }
            host.appendChild(card);
        });
    }

    function renderImages(images) {
        var table = $("#images-table");
        var tbody = fillTable(table, images, "No image tags. Set DOCKER_USERNAME and DOCKER_REPOSITORY.", 4);
        if (!tbody) {
            return;
        }
        images.forEach(function (image) {
            var tr = el("tr");
            tr.appendChild(el("td", null, image.imageName));
            var tagCell = el("td");
            tagCell.appendChild(el("code", "mono", image.tag));
            tr.appendChild(tagCell);
            tr.appendChild(el("td", "muted", image.size));
            tr.appendChild(el("td", "muted", formatTime(image.createdAt) + " · " + relativeTime(image.createdAt)));
            tbody.appendChild(tr);
        });
    }

    function alertRow(alert) {
        var severity = String(alert.severity || "INFO").toLowerCase();
        var row = el("div", "alert-row sev-" + severity);
        row.appendChild(el("span", "bar-mark"));

        var body = el("div", "alert-body");
        body.appendChild(el("p", null, alert.message));
        var meta = el("div", "alert-meta");
        meta.appendChild(el("span", null, String(alert.severity || "INFO")));
        meta.appendChild(el("span", null, alert.source || "system"));
        meta.appendChild(el("span", null, relativeTime(alert.createdAt)));
        body.appendChild(meta);
        row.appendChild(body);

        if (alert.resolvable && alert.id && state.isAdmin) {
            var button = el("button", "btn btn-sm btn-ghost", "Resolve");
            button.addEventListener("click", function () {
                button.disabled = true;
                apiPost("/api/alerts/" + alert.id + "/resolve").then(function (result) {
                    if (result && result.success) {
                        toast("Alert resolved");
                        load();
                    } else {
                        button.disabled = false;
                        toast("Could not resolve that alert", true);
                    }
                }).catch(function () {
                    button.disabled = false;
                    toast("Could not resolve that alert", true);
                });
            });
            row.appendChild(button);
        }
        return row;
    }

    function renderAlerts(alerts) {
        var strip = $("#overview-alerts");
        var list = $("#alerts-list");
        strip.innerHTML = "";
        list.innerHTML = "";

        var badge = $("#nav-alert-count");
        badge.textContent = alerts.length;
        badge.hidden = alerts.length === 0;

        if (!alerts.length) {
            strip.appendChild(el("p", "empty", "Nothing firing. Pods, deployments, nodes and builds all look healthy."));
            list.appendChild(el("p", "empty", "No alerts."));
            return;
        }
        alerts.slice(0, 6).forEach(function (alert) {
            strip.appendChild(alertRow(alert));
        });
        alerts.forEach(function (alert) {
            list.appendChild(alertRow(alert));
        });
    }

    function renderEvents(events) {
        var host = $("#events-list");
        host.innerHTML = "";
        if (!events.length) {
            host.appendChild(el("li", "empty", "No events reported."));
            return;
        }
        events.slice(0, 60).forEach(function (event) {
            var item = el("li", event.type === "Warning" ? "is-warning" : "");
            var head = el("div", "timeline-head");
            head.appendChild(el("strong", null, event.reason || "Event"));
            head.appendChild(el("code", "mono", event.object || ""));
            head.appendChild(el("span", "hint", formatTime(event.timestamp) + " · " + relativeTime(event.timestamp)));
            if (event.count > 1) {
                head.appendChild(el("span", "hint", "x" + event.count));
            }
            item.appendChild(head);
            item.appendChild(el("p", null, event.message || ""));
            host.appendChild(item);
        });
    }

    function renderNamespaces(cluster) {
        var select = $("#namespace-select");
        var namespaces = cluster.namespaces || [];
        if (!namespaces.length) {
            return;
        }
        var current = state.namespacePinned
            ? state.namespace
            : (cluster.namespace || state.namespace || namespaces[0]);
        if (namespaces.indexOf(current) < 0 && current !== "all") {
            current = namespaces[0];
        }
        if (select.dataset.filled === namespaces.join(",")) {
            select.value = current;
            return;
        }
        select.innerHTML = "";
        namespaces.forEach(function (namespace) {
            var option = el("option", null, namespace);
            option.value = namespace;
            select.appendChild(option);
        });
        var all = el("option", null, "all namespaces");
        all.value = "all";
        select.appendChild(all);
        select.dataset.filled = namespaces.join(",");
        select.value = current;
        state.namespace = select.value;
    }

    /* ------------------------------------------------------------------ logs */

    function openLogModal(title, fileName) {
        stopFollow();
        $("#log-modal").hidden = false;
        $("#log-title").textContent = title;
        state.logName = fileName;
        // A filter left over from the last pod would silently hide most of this one.
        $("#log-search").value = "";
        $("#log-body").textContent = "Loading…";
    }

    function closeLogModal() {
        stopFollow();
        $("#log-modal").hidden = true;
        state.logPod = null;
        showPodLogTools(false);
    }

    /** Container, tail and follow only make sense for a pod, not for stored logs. */
    function showPodLogTools(visible) {
        $("#log-container-field").hidden = !visible;
        $("#log-tail-field").hidden = !visible;
        $("#log-follow").hidden = !visible;
        if (!visible) {
            $("#log-live").hidden = true;
        }
    }

    function setLogText(text) {
        state.logText = (text === "" || text === null || text === undefined) ? "(empty)" : String(text);
        paintLogs();
    }

    /** One compiled needle per repaint rather than one per line. */
    function searchPattern() {
        var needle = $("#log-search").value.trim();
        if (!needle) {
            return null;
        }
        return new RegExp("(" + needle.replace(/[.*+?^${}()|[\]\\]/g, "\\$&") + ")", "ig");
    }

    function formatLogLine(line, pattern) {
        var safe = escapeHtml(line);
        if (pattern) {
            pattern.lastIndex = 0;
            safe = safe.replace(pattern, "<mark>$1</mark>");
        }
        if (/\b(error|exception|failed|fatal)\b/i.test(line)) {
            return '<span class="log-error">' + safe + "</span>";
        }
        if (/\b(warn|warning)\b/i.test(line)) {
            return '<span class="log-warn">' + safe + "</span>";
        }
        if (/\b(success|started|ready|finished)\b/i.test(line)) {
            return '<span class="log-ok">' + safe + "</span>";
        }
        return safe;
    }

    function paintLogs() {
        var body = $("#log-body");
        var pattern = searchPattern();
        body.innerHTML = String(state.logText).split("\n").map(function (line) {
            return formatLogLine(line, pattern);
        }).join("\n");
        body.scrollTop = body.scrollHeight;
    }

    /**
     * Appends one streamed line, keeping the buffer bounded.
     *
     * <p>Appends to the DOM rather than repainting: a chatty pod can produce
     * hundreds of lines a second, and re-rendering thousands of lines each time
     * would burn the tab and clear the reader's text selection. A full repaint
     * happens only when the buffer wraps, which is once every few thousand
     * lines.</p>
     */
    function appendLogLine(line) {
        var lines = state.logText && state.logText !== "(empty)" ? state.logText.split("\n") : [];
        lines.push(line);

        var body = $("#log-body");
        if (lines.length > MAX_LOG_LINES) {
            // Drop a quarter of the buffer at once so this is rare.
            state.logText = lines.slice(lines.length - Math.floor(MAX_LOG_LINES * 0.75)).join("\n");
            paintLogs();
            return;
        }
        state.logText = lines.join("\n");
        if (!body.firstChild) {
            paintLogs();
            return;
        }
        // Keep following only if the reader has not scrolled up to read history.
        var atBottom = body.scrollHeight - body.scrollTop - body.clientHeight < 40;
        body.insertAdjacentHTML("beforeend", "\n" + formatLogLine(line, searchPattern()));
        if (atBottom) {
            body.scrollTop = body.scrollHeight;
        }
    }

    function openDeploymentLogs(deployment) {
        state.logPod = null;
        openLogModal("logs · deployment/" + deployment.application, deployment.application + "-logs.txt");
        showPodLogTools(false);
        apiGet("/api/deployments/" + encodeURIComponent(deployment.application)
            + "/logs?namespace=" + encodeURIComponent(deployment.namespace || state.namespace))
            .then(function (data) {
                setLogText(data.logs);
            })
            .catch(function (error) {
                setLogText("Could not load logs: " + error.message);
            });
    }

    function openPodLogs(pod) {
        state.logPod = { name: pod.name, namespace: pod.namespace || state.namespace };
        openLogModal("logs · pod/" + pod.name, pod.name + "-logs.txt");
        showPodLogTools(true);
        $("#log-container").dataset.filled = "";
        // Stays hidden until the read says whether there is a cluster to follow.
        $("#log-follow").hidden = true;
        $("#log-follow").disabled = true;
        loadPodLogs();
    }

    function podLogQuery() {
        var pod = state.logPod;
        var query = "?namespace=" + encodeURIComponent(pod && pod.namespace ? pod.namespace : "")
            + "&tail=" + encodeURIComponent($("#log-tail").value || "200");
        var container = $("#log-container").value;
        if (container) {
            query += "&container=" + encodeURIComponent(container);
        }
        return query;
    }

    function loadPodLogs() {
        var pod = state.logPod;
        if (!pod) {
            return;
        }
        $("#log-body").textContent = "Loading…";
        apiGet("/api/pods/" + encodeURIComponent(pod.name) + "/logs" + podLogQuery())
            .then(function (data) {
                fillContainerOptions(data.containers || []);
                setLogText(data.logs);
                // Following needs a live cluster. With demo data there is nothing
                // to follow, so the button is hidden rather than shown greyed out:
                // the reason is already in the log body.
                $("#log-follow").hidden = !data.live;
                $("#log-follow").disabled = !data.live;
                $("#log-follow").title = "Stream new lines as they are written";
            })
            .catch(function (error) {
                $("#log-follow").hidden = true;
                $("#log-follow").disabled = true;
                setLogText("Could not load logs: " + error.message);
            });
    }

    function fillContainerOptions(containers) {
        var select = $("#log-container");
        // The count is part of the signature so that "no containers" cannot
        // collide with the empty reset value and skip filling the list.
        var signature = containers.length + ":" + containers.join(",");
        if (select.dataset.filled === signature) {
            return;
        }
        select.dataset.filled = signature;
        var chosen = select.value;
        select.innerHTML = "";
        if (!containers.length) {
            select.appendChild(optionEl("first container", ""));
            return;
        }
        containers.forEach(function (name) {
            select.appendChild(optionEl(name, name));
        });
        if (chosen && containers.indexOf(chosen) >= 0) {
            select.value = chosen;
        }
    }

    function optionEl(label, value) {
        var option = el("option", null, label);
        option.value = value;
        return option;
    }

    /* ----------------------------------------------------------- log follow */

    function toggleFollow() {
        if (state.logStream) {
            stopFollow();
            toast("Stopped following");
            return;
        }
        startFollow();
    }

    function startFollow() {
        var pod = state.logPod;
        if (!pod || state.logStream) {
            return;
        }
        state.logText = "";
        paintLogs();

        var stream = new EventSource("/api/pods/" + encodeURIComponent(pod.name)
            + "/logs/stream" + podLogQuery(), { withCredentials: true });
        state.logStream = stream;
        $("#log-live").hidden = false;
        $("#log-follow").textContent = "Stop";

        stream.addEventListener("line", function (event) {
            appendLogLine(event.data);
        });
        stream.addEventListener("end", function (event) {
            appendLogLine("── " + event.data);
            stopFollow();
        });
        stream.addEventListener("error", function (event) {
            // Two different things arrive as "error". The server sends a named
            // error event carrying a message; a transport failure arrives with no
            // data at all. Both stop the follow rather than letting EventSource
            // silently reconnect, which would replay the tail and staple old lines
            // onto the live ones.
            if (event && event.data) {
                appendLogLine("── " + event.data);
                stopFollow();
                toast(event.data, true);
                return;
            }
            stopFollow();
            if (stream.readyState === EventSource.CLOSED) {
                appendLogLine("── The log stream was closed. Press Follow to start again.");
                toast("Log stream closed", true);
            } else {
                appendLogLine("── The log stream ended. Press Follow to start again.");
            }
        });
    }

    function stopFollow() {
        if (state.logStream) {
            state.logStream.close();
            state.logStream = null;
        }
        var live = $("#log-live");
        if (live) {
            live.hidden = true;
        }
        var button = $("#log-follow");
        if (button) {
            button.textContent = "Follow";
        }
    }

    /* ----------------------------------------------------------- connections */

    function renderConnections(data) {
        var warning = $("#secret-warning");
        if (warning) {
            warning.hidden = data.secretsPersistent !== false;
        }
        var host = $("#connections-list");
        if (!host) {
            return;
        }

        var incoming = data.connections || [];
        var key = JSON.stringify(incoming);
        // A ten-second poll must not tear down a button in the middle of a click,
        // or throw away a "Testing…" label while the test is still running.
        if (state.connectionBusy) {
            return;
        }
        if (key === state.connectionsKey && host.firstChild) {
            return;
        }
        state.connections = incoming;
        state.connectionsKey = key;

        host.innerHTML = "";
        if (!state.connections.length) {
            host.appendChild(el("p", "empty", "Nothing connected yet. Add a cluster below and the dashboard "
                + "stops showing demo data and starts reading yours."));
            return;
        }
        state.connections.forEach(function (connection) {
            host.appendChild(connectionRow(connection));
        });
    }

    function typeLabel(type) {
        if (type === "KUBERNETES") {
            return "cluster";
        }
        if (type === "JENKINS") {
            return "jenkins";
        }
        return "registry";
    }

    function connectionRow(connection) {
        var row = el("div", "conn-row" + (connection.active ? " is-active" : ""));

        var main = el("div", "conn-main");
        var title = el("div", "conn-title");
        title.appendChild(el("strong", null, connection.name));
        title.appendChild(el("span", "tag tag-info", typeLabel(connection.type)));
        if (connection.active) {
            title.appendChild(el("span", "tag tag-good", "in use"));
        }
        main.appendChild(title);

        var summary = el("code", "mono", connection.summary || "");
        main.appendChild(summary);

        var meta = el("div", "conn-meta");
        if (connection.status === "OK") {
            meta.appendChild(el("span", "tag tag-good", "reachable"));
        } else if (connection.status === "FAILED") {
            meta.appendChild(el("span", "tag tag-critical", "unreachable"));
        } else {
            meta.appendChild(el("span", "tag tag-neutral", "not tested"));
        }
        if (connection.lastCheckedAt) {
            meta.appendChild(el("span", "muted", "checked " + relativeTime(connection.lastCheckedAt)));
        }
        if (connection.namespace) {
            meta.appendChild(el("span", "muted", "namespace " + connection.namespace));
        }
        if (connection.insecureSkipTlsVerify) {
            meta.appendChild(el("span", "tag tag-warning", "TLS not verified"));
        }
        main.appendChild(meta);

        if (connection.status === "FAILED" && connection.error) {
            main.appendChild(el("p", "conn-error", connection.error));
        }
        row.appendChild(main);

        var actions = el("div", "conn-actions");
        if (!connection.active) {
            var use = el("button", "btn btn-sm", "Use");
            use.addEventListener("click", function () {
                use.disabled = true;
                state.connectionBusy = true;
                apiPost("/api/connections/" + connection.id + "/activate")
                    .then(function () {
                        toast("Reading from " + connection.name);
                    })
                    .catch(function (error) {
                        use.disabled = false;
                        toast(error.message, true);
                    })
                    .then(function () {
                        return releaseConnections();
                    });
            });
            actions.appendChild(use);
        }

        var test = el("button", "btn btn-sm btn-ghost", "Test");
        test.addEventListener("click", function () {
            test.disabled = true;
            test.textContent = "Testing…";
            state.connectionBusy = true;
            apiPost("/api/connections/" + connection.id + "/test")
                .then(function (result) {
                    toast(result.message, !result.success);
                })
                .catch(function (error) {
                    toast(error.message, true);
                })
                .then(function () {
                    test.disabled = false;
                    test.textContent = "Test";
                    return releaseConnections();
                });
        });
        actions.appendChild(test);

        var edit = el("button", "btn btn-sm btn-ghost", "Edit");
        edit.addEventListener("click", function () {
            startEditing(connection);
        });
        actions.appendChild(edit);

        var remove = el("button", "btn btn-sm btn-ghost", "Remove");
        remove.addEventListener("click", function () {
            remove.disabled = true;
            state.connectionBusy = true;
            apiDelete("/api/connections/" + connection.id)
                .then(function () {
                    toast("Removed " + connection.name);
                    if (state.editing && state.editing.id === connection.id) {
                        stopEditing();
                    }
                })
                .catch(function (error) {
                    remove.disabled = false;
                    toast(error.message, true);
                })
                .then(function () {
                    return releaseConnections();
                });
        });
        actions.appendChild(remove);

        row.appendChild(actions);
        return row;
    }

    /** Lets the list rebuild again, and reloads so the new state is on screen. */
    function releaseConnections() {
        state.connectionBusy = false;
        state.connectionsKey = "";
        return load(false);
    }

    /* -------------------------------------------------- editing a connection */

    var SAVE_LABELS = {
        KUBERNETES: "Save cluster",
        JENKINS: "Save Jenkins",
        REGISTRY: "Save registry"
    };

    var FORM_IDS = {
        KUBERNETES: "#form-cluster",
        JENKINS: "#form-jenkins",
        REGISTRY: "#form-registry"
    };

    function submitButton(type) {
        var form = $(FORM_IDS[type]);
        return form ? form.querySelector('button[type="submit"]') : null;
    }

    function fill(selector, text) {
        var node = $(selector);
        if (node) {
            node.value = text === null || text === undefined ? "" : text;
        }
    }

    function startEditing(connection) {
        switchTab("connections");
        state.editing = { id: connection.id, type: connection.type };

        if (connection.type === "KUBERNETES") {
            setClusterMode(connection.authMode === "KUBECONFIG" ? "KUBECONFIG" : "TOKEN");
            fill("#cluster-name", connection.name);
            fill("#cluster-api-url", connection.apiUrl);
            fill("#cluster-namespace", connection.namespace);
            fill("#cluster-context", connection.contextName);
            fill("#cluster-token", "");
            fill("#cluster-ca", "");
            $("#cluster-insecure").checked = !!connection.insecureSkipTlsVerify;
            $("#cluster-token").placeholder = connection.hasSecret
                ? "leave blank to keep the stored token" : "service account token";
            $("#cluster-ca").placeholder = connection.hasCaCert
                ? "leave blank to keep the stored certificate" : "-----BEGIN CERTIFICATE-----";
            if (connection.authMode === "KUBECONFIG") {
                offerContexts(connection);
            }
        } else if (connection.type === "JENKINS") {
            fill("#jenkins-name", connection.name);
            fill("#jenkins-url", connection.baseUrl);
            fill("#jenkins-user", connection.username);
            fill("#jenkins-jobs", connection.jobs);
            fill("#jenkins-token", "");
            $("#jenkins-token").placeholder = connection.hasSecret
                ? "leave blank to keep the stored token" : "not the account password";
        } else {
            fill("#registry-name", connection.name);
            fill("#registry-user", connection.username);
            fill("#registry-repos", connection.repositories);
            fill("#registry-token", "");
            $("#registry-token").placeholder = connection.hasSecret
                ? "leave blank to keep the stored token" : "optional";
        }

        var button = submitButton(connection.type);
        if (button) {
            button.textContent = "Update " + connection.name;
            button.scrollIntoView({ behavior: "smooth", block: "center" });
        }
        toast("Editing " + connection.name + ". Leave a token blank to keep the stored one.");
    }

    function stopEditing() {
        var type = state.editing ? state.editing.type : null;
        state.editing = null;
        if (!type) {
            return;
        }
        var button = submitButton(type);
        if (button) {
            button.textContent = SAVE_LABELS[type] || "Save";
        }
    }

    /** Uses the stored kubeconfig to show which contexts can be chosen. */
    function offerContexts(connection) {
        apiGet("/api/connections/" + connection.id + "/contexts")
            .then(function (contexts) {
                if (contexts && contexts.length) {
                    $("#cluster-context").placeholder = contexts.join(", ");
                }
            })
            .catch(function () {
                // the placeholder is a convenience; a failure here is not worth a toast
            });
    }

    function setClusterMode(mode) {
        $$("#cluster-mode .seg-btn").forEach(function (button) {
            var chosen = button.dataset.mode === mode;
            button.classList.toggle("is-active", chosen);
            button.setAttribute("aria-pressed", chosen ? "true" : "false");
        });
        $$("#form-cluster [data-mode-panel]").forEach(function (panel) {
            panel.hidden = panel.dataset.modePanel !== mode;
        });
    }

    /**
     * Saves a connection, then immediately checks it, because a form that says
     * "saved" while the cluster is unreachable is not much use.
     */
    function saveConnection(request, form, button) {
        if (button) {
            button.disabled = true;
        }
        state.connectionBusy = true;
        request.then(function (view) {
            toast("Saved " + view.name);
            if (form) {
                form.reset();
            }
            stopEditing();
            return apiPost("/api/connections/" + view.id + "/test").then(function (result) {
                toast(result.message, !result.success);
            });
        }).catch(function (error) {
            toast(error.message, true);
        }).then(function () {
            if (button) {
                button.disabled = false;
            }
            return releaseConnections();
        });
    }

    /** POST for a new connection, PUT when one is being edited. */
    function sendConnection(type, body) {
        if (state.editing && state.editing.type === type) {
            return apiPut("/api/connections/" + state.editing.id, body);
        }
        return apiPost("/api/connections", body);
    }

    function value(selector) {
        var node = $(selector);
        return node ? node.value.trim() : "";
    }

    function submitCluster(event) {
        event.preventDefault();
        var form = $("#form-cluster");
        var button = form.querySelector('button[type="submit"]');
        var active = $("#cluster-mode .seg-btn.is-active");
        var mode = active ? active.dataset.mode : "TOKEN";

        if (mode === "KUBECONFIG") {
            var input = $("#cluster-file");
            var editingCluster = state.editing && state.editing.type === "KUBERNETES";
            if (!input.files || !input.files.length) {
                if (!editingCluster) {
                    toast("Choose a kubeconfig file first", true);
                    return;
                }
                // Editing without re-uploading: keep the stored file, change the rest.
                saveConnection(sendConnection("KUBERNETES", {
                    type: "KUBERNETES",
                    authMode: "KUBECONFIG",
                    active: true,
                    name: value("#cluster-name"),
                    contextName: value("#cluster-context"),
                    namespace: value("#cluster-namespace"),
                    insecureSkipTlsVerify: $("#cluster-insecure").checked
                }), form, button);
                return;
            }
            if (input.files[0].size > 400 * 1024) {
                toast("That file is far larger than a kubeconfig. Check you picked the right one.", true);
                return;
            }
            var upload = new FormData();
            upload.append("file", input.files[0]);
            upload.append("name", value("#cluster-name") || input.files[0].name);
            upload.append("contextName", value("#cluster-context"));
            upload.append("namespace", value("#cluster-namespace"));
            upload.append("insecureSkipTlsVerify", $("#cluster-insecure").checked ? "true" : "false");
            if (editingCluster) {
                upload.append("id", state.editing.id);
            }
            saveConnection(apiPost("/api/connections/kubeconfig", upload), form, button);
            return;
        }

        if (!value("#cluster-api-url")) {
            toast("An API server URL is required, for example https://10.0.1.20:6443", true);
            return;
        }
        saveConnection(sendConnection("KUBERNETES", {
            type: "KUBERNETES",
            authMode: "TOKEN",
            active: true,
            name: value("#cluster-name"),
            apiUrl: value("#cluster-api-url"),
            secret: value("#cluster-token"),
            caCert: value("#cluster-ca"),
            insecureSkipTlsVerify: $("#cluster-insecure").checked,
            namespace: value("#cluster-namespace")
        }), form, button);
    }

    function submitJenkins(event) {
        event.preventDefault();
        var form = $("#form-jenkins");
        if (!value("#jenkins-url")) {
            toast("A Jenkins URL is required, for example http://10.0.1.15:8080", true);
            return;
        }
        saveConnection(sendConnection("JENKINS", {
            type: "JENKINS",
            active: true,
            name: value("#jenkins-name"),
            baseUrl: value("#jenkins-url"),
            username: value("#jenkins-user"),
            secret: value("#jenkins-token"),
            jobs: value("#jenkins-jobs")
        }), form, form.querySelector('button[type="submit"]'));
    }

    function submitRegistry(event) {
        event.preventDefault();
        var form = $("#form-registry");
        if (!value("#registry-user") || !value("#registry-repos")) {
            toast("A Docker Hub user and at least one repository are required", true);
            return;
        }
        saveConnection(sendConnection("REGISTRY", {
            type: "REGISTRY",
            active: true,
            name: value("#registry-name"),
            username: value("#registry-user"),
            repositories: value("#registry-repos"),
            secret: value("#registry-token")
        }), form, form.querySelector('button[type="submit"]'));
    }

    function filterPodsByDeployment(deployment) {
        switchTab("workloads");
        var input = $('input[data-filter="pods-table"]');
        input.value = deployment.application;
        applyFilter(input);
        $("#pods-table").scrollIntoView({ behavior: "smooth", block: "center" });
    }

    /* --------------------------------------------------------------- filters */

    function applyFilter(input) {
        var tableId = input.dataset.filter;
        var needle = input.value.trim().toLowerCase();
        $$("#" + tableId + " tbody tr").forEach(function (row) {
            if (row.querySelector(".empty")) {
                return;
            }
            row.style.display = !needle || row.textContent.toLowerCase().indexOf(needle) >= 0 ? "" : "none";
        });
    }

    /* ------------------------------------------------------------------ tabs */

    function switchTab(name) {
        // The name can come from the URL hash, where anything is possible; an
        // unknown one would otherwise hide every pane and leave a blank page.
        if (!TITLES[name]) {
            name = "overview";
        }
        $$(".nav-item").forEach(function (item) {
            item.classList.toggle("is-active", item.dataset.tab === name);
        });
        $$(".tab").forEach(function (tabPane) {
            tabPane.classList.toggle("is-active", tabPane.id === "tab-" + name);
        });
        var title = TITLES[name] || TITLES.overview;
        $("#page-title").textContent = title[0];
        $("#page-subtitle").textContent = title[1];
        if (window.location.hash !== "#" + name) {
            window.history.replaceState(null, "", "#" + name);
        }
    }

    /* ------------------------------------------------------------------ load */

    function load(showSpinner) {
        var button = $("#refresh-now");
        if (showSpinner) {
            button.classList.add("is-spinning");
        }
        var query = state.namespace ? "?namespace=" + encodeURIComponent(state.namespace) : "";
        return apiGet("/api/overview" + query)
            .then(function (data) {
                render(data);
            })
            .catch(function (error) {
                toast("Refresh failed: " + error.message, true);
            })
            .then(function () {
                button.classList.remove("is-spinning");
            });
    }

    function schedule() {
        if (state.timer) {
            clearInterval(state.timer);
            state.timer = null;
        }
        if (state.refreshMs > 0) {
            state.timer = setInterval(function () {
                load(false);
            }, state.refreshMs);
        }
    }

    /* ------------------------------------------------------------------ init */

    function init() {
        var savedTheme = null;
        try {
            savedTheme = window.localStorage.getItem("dashboard-theme");
        } catch (ignored) {
            savedTheme = null;
        }
        if (savedTheme) {
            document.documentElement.setAttribute("data-theme", savedTheme);
        }

        $$(".nav-item").forEach(function (item) {
            item.addEventListener("click", function () {
                switchTab(item.dataset.tab);
            });
        });
        $$("[data-goto]").forEach(function (button) {
            button.addEventListener("click", function () {
                switchTab(button.dataset.goto);
            });
        });
        if (window.location.hash) {
            switchTab(window.location.hash.replace("#", ""));
        }

        $("#sidebar-toggle").addEventListener("click", function () {
            $(".layout").classList.toggle("is-collapsed");
        });

        $("#theme-toggle").addEventListener("click", function () {
            var next = document.documentElement.getAttribute("data-theme") === "light" ? "dark" : "light";
            document.documentElement.setAttribute("data-theme", next);
            try {
                window.localStorage.setItem("dashboard-theme", next);
            } catch (ignored) {
                // storage may be unavailable; the theme still applies for this visit
            }
            if (state.data) {
                render(state.data);
            }
        });

        $("#refresh-now").addEventListener("click", function () {
            apiPost("/api/refresh").then(function () {
                return load(true);
            }).catch(function () {
                load(true);
            });
        });

        $("#refresh-select").addEventListener("change", function (event) {
            state.refreshMs = Number(event.target.value);
            schedule();
        });

        $("#namespace-select").addEventListener("change", function (event) {
            state.namespace = event.target.value;
            state.namespacePinned = true;
            load(true);
        });

        $$("input[data-filter]").forEach(function (input) {
            input.addEventListener("input", function () {
                applyFilter(input);
            });
        });

        $("#log-close").addEventListener("click", closeLogModal);
        $("#log-modal").addEventListener("click", function (event) {
            if (event.target === $("#log-modal")) {
                closeLogModal();
            }
        });
        $("#log-follow").addEventListener("click", toggleFollow);
        $("#log-container").addEventListener("change", function () {
            if (state.logStream) {
                stopFollow();
                startFollow();
            } else {
                loadPodLogs();
            }
        });
        $("#log-tail").addEventListener("change", function () {
            if (state.logStream) {
                stopFollow();
                startFollow();
            } else {
                loadPodLogs();
            }
        });

        // connections
        $("#form-cluster").addEventListener("submit", submitCluster);
        $("#form-jenkins").addEventListener("submit", submitJenkins);
        $("#form-registry").addEventListener("submit", submitRegistry);
        $$("#cluster-mode .seg-btn").forEach(function (button) {
            button.addEventListener("click", function () {
                setClusterMode(button.dataset.mode);
            });
        });
        setClusterMode("TOKEN");
        $("#log-search").addEventListener("input", paintLogs);
        $("#log-wrap").addEventListener("click", function () {
            $("#log-body").classList.toggle("wrap");
        });
        $("#log-copy").addEventListener("click", function () {
            navigator.clipboard.writeText(state.logText).then(function () {
                toast("Logs copied");
            }).catch(function () {
                toast("Clipboard not available", true);
            });
        });
        $("#log-download").addEventListener("click", function () {
            var blob = new Blob([state.logText], { type: "text/plain" });
            var link = el("a");
            link.href = URL.createObjectURL(blob);
            link.download = state.logName;
            link.click();
            URL.revokeObjectURL(link.href);
        });

        document.addEventListener("keydown", function (event) {
            if (event.key === "Escape") {
                closeLogModal();
                hideTooltip();
            }
        });
        // A stream left open after the tab closes would hold a thread on the server.
        window.addEventListener("beforeunload", stopFollow);
        window.addEventListener("scroll", hideTooltip, true);

        load(true);
        schedule();
    }

    if (document.readyState === "loading") {
        document.addEventListener("DOMContentLoaded", init);
    } else {
        init();
    }

    window.dashboard = { render: render, load: load };
})();
