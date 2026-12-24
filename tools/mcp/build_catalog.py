#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Ezer authors
"""Generate data/src/main/assets/mcp/catalog.json from a curated service list plus shared translations.

The catalog is declarative and secret-free: presets only describe connection shape (transport, auth,
endpoint/command template, fields). Tool directories and schemas are discovered from the live server,
never written here. Descriptions are our own words; service names stay in their original language.

Usage:
  build_catalog.py            write data/src/main/assets/mcp/catalog.json
  build_catalog.py --check    write to a temp file and compare with the committed asset (exit 1 on mismatch)
"""

import argparse
import json
import os
import sys
import tempfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "tools"))
from repo_paths import asset_path as _asset_path
ASSET = _asset_path(ROOT, "mcp/catalog.json")

# --- capability summaries (one line each), English only; add locales per entry ---------------------------
SUMMARIES = {
    "files": {"en": "Read, write and search files"},
    "git": {"en": "Git repositories and version control"},
    "code": {"en": "Code review and repository analysis"},
    "ci": {"en": "Builds, deployments and CI/CD"},
    "database": {"en": "Query and manage a database"},
    "web": {"en": "Fetch and read web pages"},
    "search": {"en": "Search the web"},
    "browser": {"en": "Automate a web browser"},
    "chat": {"en": "Send and read messages"},
    "email": {"en": "Send and read email"},
    "docs": {"en": "Notes, documents and wikis"},
    "tasks": {"en": "Tasks, projects and issues"},
    "calendar": {"en": "Calendar and scheduling"},
    "design": {"en": "Design and collaborate"},
    "cloud": {"en": "Manage cloud resources"},
    "llm": {"en": "Large language models"},
    "vector": {"en": "Vector search and embeddings"},
    "analytics": {"en": "Query and visualize data"},
    "payments": {"en": "Payments and billing"},
    "security": {"en": "Security scanning and analysis"},
    "media": {"en": "Generate and edit images"},
    "maps": {"en": "Maps and geolocation"},
    "time": {"en": "Time and scheduling helpers"},
    "memory": {"en": "Persistent knowledge and memory"},
    "crm": {"en": "Customer relationship management"},
}

# --- field labels, English only; add locales per entry ---------------------------------------------------
LABELS = {
    "api_key": {"en": "API Key"},
    "token": {"en": "Token"},
    "secret": {"en": "Secret"},
    "access_token": {"en": "Access token"},
    "tenant": {"en": "Tenant"},
    "workspace": {"en": "Workspace"},
    "region": {"en": "Region"},
    "base_url": {"en": "Server URL"},
    "project": {"en": "Project"},
    "repository": {"en": "Repository"},
    "channel": {"en": "Channel"},
}


def label(key):
    return LABELS[key]


def summary(key):
    return SUMMARIES[key]


# --- service builders -----------------------------------------------------------
# Remote presets use remote(); there is no "REST API" shape: an entry exists only when the vendor
# hosts a real MCP server. A service tuple is (id, name, category, transport, auth, endpoint|command, fields, official_source,
# summary_key, package_spec). fields are (id, secret, required, target, name, label_key); the name
# holds the header / env-var name, empty for bearer/url/argv. package_spec is (ecosystem, name,
# version, source) and only for stdio.

def remote(sid, name, category, endpoint, source, sumkey, auth="oauth", transport="streamable-http", fields=()):
    return (sid, name, category, transport, auth, endpoint, list(fields), source, sumkey, None)


def stdio(sid, name, category, binname, source, sumkey, eco, pkg, ver, auth="none", fields=(), args=()):
    return (sid, name, category, "stdio", auth, [binname, *args], list(fields), source, sumkey, (eco, pkg, ver, source))


# Auth / field shorthands
BEARER_KEY = [("api_key", True, True, "bearer", "", "api_key")]

SERVICES = [
    # ===== stdio: official / verifiable packages, versions pinned from the live registry =====
    stdio("filesystem", "Filesystem", "files", "mcp-server-filesystem",
          "https://www.npmjs.com/package/@modelcontextprotocol/server-filesystem", "files",
          "npm", "@modelcontextprotocol/server-filesystem", "2.4.0", args=["/workspace"]),
    stdio("memory", "Memory", "memory", "mcp-server-memory",
          "https://www.npmjs.com/package/@modelcontextprotocol/server-memory", "memory",
          "npm", "@modelcontextprotocol/server-memory", "2.2.1"),
    stdio("sequential-thinking", "Sequential Thinking", "llm", "mcp-server-sequential-thinking",
          "https://www.npmjs.com/package/@modelcontextprotocol/server-sequential-thinking", "llm",
          "npm", "@modelcontextprotocol/server-sequential-thinking", "2.2.0"),
    stdio("everything", "Everything", "files", "mcp-server-everything",
          "https://www.npmjs.com/package/@modelcontextprotocol/server-everything", "files",
          "npm", "@modelcontextprotocol/server-everything", "2.3.1", args=["/workspace"]),
    stdio("postgres", "PostgreSQL", "database", "mcp-server-postgres",
          "https://www.npmjs.com/package/@modelcontextprotocol/server-postgres", "database",
          "npm", "@modelcontextprotocol/server-postgres", "0.6.2", auth="fields",
          fields=[("connection_string", True, True, "env", "DATABASE_URL", "secret")]),
    stdio("redis", "Redis", "database", "mcp-server-redis",
          "https://www.npmjs.com/package/@modelcontextprotocol/server-redis", "database",
          "npm", "@modelcontextprotocol/server-redis", "2025.4.25"),
    stdio("puppeteer", "Puppeteer", "browser", "mcp-server-puppeteer",
          "https://www.npmjs.com/package/@modelcontextprotocol/server-puppeteer", "browser",
          "npm", "@modelcontextprotocol/server-puppeteer", "2025.5.12"),
    stdio("brave-search", "Brave Search", "search", "mcp-server-brave-search",
          "https://www.npmjs.com/package/@modelcontextprotocol/server-brave-search", "search",
          "npm", "@modelcontextprotocol/server-brave-search", "0.6.2", auth="fields",
          fields=[("api_key", True, True, "env", "BRAVE_API_KEY", "api_key")]),
    stdio("google-maps", "Google Maps", "maps", "mcp-server-google-maps",
          "https://www.npmjs.com/package/@modelcontextprotocol/server-google-maps", "maps",
          "npm", "@modelcontextprotocol/server-google-maps", "0.6.2", auth="fields",
          fields=[("api_key", True, True, "env", "GOOGLE_MAPS_API_KEY", "api_key")]),
    stdio("slack", "Slack", "chat", "mcp-server-slack",
          "https://www.npmjs.com/package/@modelcontextprotocol/server-slack", "chat",
          "npm", "@modelcontextprotocol/server-slack", "2025.4.25", auth="fields",
          fields=[("token", True, True, "env", "SLACK_BOT_TOKEN", "token")]),
    stdio("playwright", "Playwright", "browser", "playwright-mcp-server",
          "https://www.npmjs.com/package/@executeautomation/playwright-mcp-server", "browser",
          "npm", "@executeautomation/playwright-mcp-server", "1.0.12"),
    stdio("fetch", "Fetch", "web", "mcp-server-fetch",
          "https://pypi.org/project/mcp-server-fetch/", "web",
          "pypi", "mcp-server-fetch", "2026.11.18"),
    stdio("time", "Time", "time", "mcp-server-time",
          "https://pypi.org/project/mcp-server-time/", "time",
          "pypi", "mcp-server-time", "2026.11.18"),
    stdio("git", "Git", "git", "mcp-server-git",
          "https://pypi.org/project/mcp-server-git/", "git",
          "pypi", "mcp-server-git", "2026.11.18"),
    stdio("sqlite", "SQLite", "database", "mcp-server-sqlite",
          "https://pypi.org/project/mcp-server-sqlite/", "database",
          "pypi", "mcp-server-sqlite", "2025.4.25"),

    stdio("mariadb", "MariaDB", "database", "mcp-server-mariadb", "https://pypi.org/project/mcp-server-mariadb/", "database", "pypi", "mcp-server-mariadb", "0.1.2"),
    stdio("mysql", "MySQL", "database", "mcp-server-mysql", "https://pypi.org/project/mcp-server-mysql/", "database", "pypi", "mcp-server-mysql", "0.1.4"),
    stdio("docker", "Docker", "ci", "mcp-server-docker", "https://pypi.org/project/mcp-server-docker/", "ci", "pypi", "mcp-server-docker", "0.3.0"),
    stdio("kubernetes", "Kubernetes", "cloud", "mcp-server-kubernetes", "https://pypi.org/project/mcp-server-kubernetes/", "cloud", "pypi", "mcp-server-kubernetes", "0.1.6"),

    # ===== remote: vendor-hosted MCP servers only =====
    # Every endpoint below is the vendor's own MCP server, probed with check_catalog.py --online:
    # either the handshake succeeds, or it answers 401 with OAuth resource metadata. "oauth" presets
    # additionally need dynamic client registration, since the app signs in as a registered public
    # client. A plain REST API root is never a preset; services without a hosted MCP server are left out.

    # AI / large language models
    remote("huggingface", "Hugging Face", "llm", "https://huggingface.co/mcp", "https://huggingface.co/settings/mcp", "llm",
           auth="fields", fields=[("token", True, False, "bearer", "", "token")]),
    remote("replicate", "Replicate", "llm", "https://mcp.replicate.com/mcp", "https://replicate.com/docs/reference/mcp", "llm"),

    # web search
    remote("exa", "Exa", "search", "https://mcp.exa.ai/mcp", "https://exa.ai", "search", auth="none"),
    remote("tavily", "Tavily", "search", "https://mcp.tavily.com/mcp", "https://docs.tavily.com/documentation/mcp", "search"),
    remote("you", "You.com", "search", "https://api.you.com/mcp", "https://documentation.you.com/developer-resources/mcp-server", "search"),
    remote("serpapi", "SerpAPI", "search", "https://mcp.serpapi.com/mcp", "https://github.com/serpapi/serpapi-mcp", "search",
           auth="fields", fields=BEARER_KEY),

    # databases & data stores
    remote("neon", "Neon", "database", "https://mcp.neon.tech/mcp", "https://neon.com/docs/ai/neon-mcp-server", "database"),
    remote("supabase", "Supabase", "database", "https://mcp.supabase.com/mcp", "https://supabase.com/docs/guides/getting-started/mcp", "database"),
    remote("planetscale", "PlanetScale", "database", "https://mcp.pscale.dev/mcp/planetscale", "https://planetscale.com/docs/connect/mcp", "database"),
    remote("clickhouse", "ClickHouse", "database", "https://mcp.clickhouse.cloud/mcp", "https://clickhouse.com/docs/use-cases/AI/MCP/remote_mcp", "database"),
    remote("cockroachdb", "CockroachDB", "database", "https://cockroachlabs.cloud/mcp", "https://www.cockroachlabs.com/docs/cockroachcloud/connect-to-the-cockroachdb-cloud-mcp-server", "database"),

    # developer tools, git hosting, CI/CD, observability
    # GitHub's sign-in server has no dynamic client registration, so its hosted server takes a personal access token.
    remote("github", "GitHub", "git", "https://api.githubcopilot.com/mcp/", "https://github.com/github/github-mcp-server", "git",
           auth="fields", fields=[("token", True, True, "bearer", "", "token")]),
    remote("gitlab", "GitLab", "git", "https://gitlab.com/api/v4/mcp", "https://docs.gitlab.com/user/gitlab_duo/model_context_protocol/mcp_server/", "git"),
    remote("buildkite", "Buildkite", "ci", "https://mcp.buildkite.com/mcp", "https://buildkite.com/docs/apis/mcp-server", "ci"),
    remote("datadog", "Datadog", "analytics", "https://mcp.datadoghq.com/api/unstable/mcp-server/mcp", "https://docs.datadoghq.com/bits_ai/mcp_server/", "analytics"),
    remote("grafana", "Grafana", "analytics", "https://mcp.grafana.com/mcp", "https://grafana.com/docs/grafana-cloud/", "analytics"),
    remote("sentry", "Sentry", "analytics", "https://mcp.sentry.dev/mcp", "https://docs.sentry.io/product/sentry-mcp/", "analytics"),
    remote("newrelic", "New Relic", "analytics", "https://mcp.newrelic.com/mcp/", "https://docs.newrelic.com/docs/agentic-ai/mcp/overview/", "analytics"),

    # cloud & hosting
    remote("vercel", "Vercel", "cloud", "https://mcp.vercel.com", "https://vercel.com/docs/mcp/vercel-mcp", "cloud"),
    remote("netlify", "Netlify", "cloud", "https://netlify-mcp.netlify.app/mcp", "https://docs.netlify.com/build/build-with-ai/netlify-mcp-server/", "cloud"),
    remote("cloudflare", "Cloudflare", "cloud", "https://mcp.cloudflare.com/mcp", "https://developers.cloudflare.com/agents/model-context-protocol/mcp-servers-for-cloudflare/", "cloud"),
    remote("heroku", "Heroku", "cloud", "https://mcp.heroku.com/mcp", "https://devcenter.heroku.com/articles/heroku-mcp-server", "cloud"),
    remote("render", "Render", "cloud", "https://mcp.render.com/mcp", "https://render.com/docs/mcp-server", "cloud",
           auth="fields", fields=BEARER_KEY),
    remote("railway", "Railway", "cloud", "https://mcp.railway.com/mcp", "https://railway.com", "cloud"),
    remote("digitalocean", "DigitalOcean", "cloud", "https://apps.mcp.digitalocean.com/mcp", "https://docs.digitalocean.com/reference/mcp/", "cloud"),

    # documents & productivity
    remote("notion", "Notion", "docs", "https://mcp.notion.com/mcp", "https://developers.notion.com/docs/mcp", "docs"),
    remote("confluence", "Confluence", "docs", "https://mcp.atlassian.com/v1/mcp", "https://www.atlassian.com/platform/remote-mcp-server", "docs"),
    remote("dropbox", "Dropbox", "docs", "https://mcp.dropbox.com/mcp", "https://www.dropbox.com/developers", "docs"),
    remote("airtable", "Airtable", "docs", "https://mcp.airtable.com/mcp", "https://support.airtable.com/docs/using-the-airtable-mcp-server", "docs"),
    remote("coda", "Coda", "docs", "https://coda.io/apis/mcp", "https://coda.io/developers", "docs"),
    remote("readwise", "Readwise", "docs", "https://mcp2.readwise.io/mcp", "https://readwise.io/mcp", "docs"),
    remote("todoist", "Todoist", "tasks", "https://ai.todoist.net/mcp", "https://developer.todoist.com", "tasks"),

    # tasks & project tracking
    remote("linear", "Linear", "tasks", "https://mcp.linear.app/mcp", "https://linear.app/docs/mcp", "tasks"),
    remote("clickup", "ClickUp", "tasks", "https://mcp.clickup.com/mcp", "https://clickup.com", "tasks"),
    remote("monday", "monday.com", "tasks", "https://mcp.monday.com/mcp", "https://developer.monday.com/apps/docs/mondaycom-mcp-integration", "tasks"),
    remote("shortcut", "Shortcut", "tasks", "https://mcp.shortcut.com/mcp", "https://developer.shortcut.com", "tasks"),
    remote("basecamp", "Basecamp", "tasks", "https://mcp.basecamp.com/mcp", "https://basecamp.com", "tasks"),

    # communication & email
    remote("intercom", "Intercom", "chat", "https://mcp.intercom.com/mcp", "https://developers.intercom.com/docs/guides/mcp", "chat"),
    remote("resend", "Resend", "email", "https://mcp.resend.com/mcp", "https://resend.com/docs/knowledge-base/mcp-server", "email"),
    remote("mailchimp", "Mailchimp", "email", "https://mcp.mailchimp.com/mcp", "https://mailchimp.com/developer/", "email"),
    remote("klaviyo", "Klaviyo", "email", "https://mcp.klaviyo.com/mcp", "https://developers.klaviyo.com/en/docs/klaviyo_mcp_server", "email"),
    remote("customerio", "Customer.io", "email", "https://mcp.customer.io/mcp", "https://docs.customer.io/ai/mcp-server/", "email"),

    # design & collaboration
    remote("figma", "Figma", "design", "https://mcp.figma.com/mcp", "https://developers.figma.com/docs/figma-mcp-server/", "design"),
    remote("canva", "Canva", "design", "https://mcp.canva.com/mcp", "https://www.canva.com", "design"),
    remote("miro", "Miro", "design", "https://mcp.miro.com/", "https://developers.miro.com/docs/miro-mcp", "design"),
    remote("lucid", "Lucid", "design", "https://mcp.lucid.app/mcp", "https://help.lucid.co", "design"),

    # CRM
    remote("salesforce", "Salesforce", "crm", "https://api.salesforce.com/platform/mcp/v1-beta.2/platform/sobject-all",
           "https://developer.salesforce.com", "crm"),
    remote("close", "Close", "crm", "https://mcp.close.com/mcp", "https://www.close.com", "crm"),

    # payments
    remote("stripe", "Stripe", "payments", "https://mcp.stripe.com", "https://docs.stripe.com/mcp", "payments"),
    remote("square", "Square", "payments", "https://mcp.squareup.com/mcp", "https://developer.squareup.com/docs/mcp", "payments"),
    remote("paypal", "PayPal", "payments", "https://mcp.paypal.com/mcp", "https://developer.paypal.com/tools/mcp-server/", "payments"),

    # media & maps
    remote("cloudinary", "Cloudinary", "media", "https://asset-management.mcp.cloudinary.com/mcp", "https://cloudinary.com/documentation/cloudinary_llm_mcp", "media"),
    remote("mux", "Mux", "media", "https://mcp.mux.com/mcp", "https://www.mux.com/docs/integrations/mcp-server", "media"),
    remote("mapbox", "Mapbox", "maps", "https://mcp.mapbox.com/mcp", "https://docs.mapbox.com/api/guides/mcp-server/", "maps"),
]


def build(entry):
    (sid, name, category, transport, auth, ep, fields, source, sumkey, pkg) = entry
    p = {
        "id": sid,
        "name": name,
        "summary": summary(sumkey),
        "category": category,
        "transport": transport,
        "auth": auth,
        "officialSource": source,
    }
    if transport == "stdio":
        p["command"] = list(ep)
        if pkg is not None:
            eco, pname, ver, psrc = pkg
            p["packageSpec"] = {"ecosystem": eco, "name": pname, "version": ver, "source": psrc}
    else:
        p["endpoint"] = ep
    if fields:
        p["fields"] = [
            {"id": fid, "label": label(lkey), "secret": sec, "required": req, "target": tgt, "name": nm}
            for (fid, sec, req, tgt, nm, lkey) in fields
        ]
    return p


def generate():
    presets = [build(e) for e in SERVICES]
    ids = [p["id"] for p in presets]
    assert len(ids) == len(set(ids)), "duplicate preset ids"
    data = {"formatVersion": 1, "presets": presets}
    return json.dumps(data, ensure_ascii=False, indent=1) + "\n"


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--check", action="store_true")
    a = ap.parse_args()
    text = generate()
    if a.check:
        if not os.path.isfile(ASSET) or open(ASSET, encoding="utf-8").read() != text:
            print("catalog.json differs from the generator; run tools/mcp/build_catalog.py", file=sys.stderr)
            sys.exit(1)
        print(f"ok {len(SERVICES)} presets")
        return
    os.makedirs(os.path.dirname(ASSET), exist_ok=True)
    open(ASSET, "w", encoding="utf-8", newline="\n").write(text)
    print(f"wrote {len(SERVICES)} presets to {os.path.relpath(ASSET, ROOT)}")


if __name__ == "__main__":
    main()
