# TraceMind — Developer Intelligence Platform

**Understand your codebase. Trace dependencies. Assess change risk before merging.**

[![Live Demo](https://img.shields.io/badge/Live%20Demo-Open%20TraceMind-7c3aed?style=for-the-badge)](https://tracemind-frontend.onrender.com/)
[![GitHub Repository](https://img.shields.io/badge/GitHub-Source%20Code-181717?style=for-the-badge&logo=github)](https://github.com/Aditya957258/TraceMind)

TraceMind is a full-stack developer intelligence platform that helps developers understand GitHub repositories, explore project structures, analyze dependencies, identify potential code risks, and evaluate the impact of changes before merging them.

It combines repository analysis, dependency insights, rule-based risk detection, and AI-assisted diff analysis in one developer-focused workspace.

---

## Table of Contents

- [Overview](#overview)
- [Key Features](#key-features)
- [How TraceMind Works](#how-tracemind-works)
- [AI-Powered Change Risk Analysis](#ai-powered-change-risk-analysis)
- [Technology Stack](#technology-stack)
- [Architecture](#architecture)
- [Getting Started](#getting-started)
- [Environment Configuration](#environment-configuration)
- [Running the Application](#running-the-application)
- [API Overview](#api-overview)
- [Testing and Quality](#testing-and-quality)
- [Security](#security)
- [Roadmap](#roadmap)
- [Project Structure](#project-structure)
- [Author](#author)

---

## Overview

Understanding an unfamiliar or growing software repository can be difficult. Developers often need to navigate multiple directories, identify dependencies, inspect code patterns, and determine whether a proposed change could introduce problems.

TraceMind aims to make this process easier by providing a centralized view of repository intelligence.

With TraceMind, developers can:

- Connect and manage GitHub repositories.
- Explore repository files, folders, and technologies.
- Analyze dependencies between supported source files.
- Identify selected code-quality and security-related patterns.
- Compare branches and inspect code changes.
- Evaluate change risk using structured findings and risk scoring.
- Use AI-assisted analysis to identify potential issues in changed code.

**Project goal:** Make repository understanding and change-impact assessment more accessible, structured, and useful for everyday software development.

## Key Features

### 1. GitHub Repository Management

- Add and manage GitHub repositories.
- Retrieve repository metadata.
- Validate repository URLs.
- Prevent duplicate repository entries.
- Check repository connection and accessibility status.

### 2. Repository Structure Analysis

Explore the structure of a repository and understand its organization.

- Inspect files and directories.
- Identify important project areas.
- Review detected technologies and repository metadata.
- Understand the overall organization of a codebase.

### 3. Dependency Analysis

Analyze supported source files to identify relationships between files and components.

- Detect supported import statements.
- Identify dependency relationships.
- Explore connections between source files.
- Support dependency-oriented impact analysis.

Dependency coverage depends on the supported languages and import patterns.

### 4. Code Analysis

Identify selected code patterns that may indicate potential issues.

- Detect supported security-related patterns.
- Report findings with file and line information where available.
- Classify findings by severity.
- Present structured analysis results.

TraceMind's findings are intended to assist code review, not replace a comprehensive security audit.

### 5. Risk Scoring

Evaluate potential code risk using structured findings.

- Calculate an overall risk score.
- Classify risk levels.
- Consider finding severity.
- Highlight higher-impact findings.

### 6. Branch Comparison and Change Risk

Compare GitHub branches or references to understand the potential impact of code changes.

- Retrieve changed-file information.
- Prepare and inspect available patches.
- Identify selected risky changes.
- Generate structured change-risk findings.
- Evaluate potential impact before merging.

### 7. AI-Assisted Change Analysis

TraceMind includes a provider-based AI analysis workflow for reviewing supported code changes.

- Analyze prepared GitHub diffs.
- Generate structured AI findings.
- Validate findings against actual added-line evidence.
- Reject findings that cannot be grounded in the available patch.
- Track AI analysis status and patch coverage.
- Support Ollama and optional OpenAI integration.

---

## How TraceMind Works

The general workflow is:

1. **Connect a repository:** Add a GitHub repository to your workspace.
2. **Analyze the codebase:** Retrieve repository information and inspect its structure.
3. **Explore dependencies:** Identify supported relationships between source files.
4. **Review findings:** Examine detected code patterns and risk indicators.
5. **Compare changes:** Select a base and head branch or reference.
6. **Prepare the diff:** Retrieve and prepare supported patches for analysis.
7. **Run AI analysis:** Send prepared changes to the configured AI provider.
8. **Validate findings:** Check whether reported findings are supported by actual added-line evidence.
9. **Review change risk:** Examine the resulting findings, risk score, and analysis status.

The AI analysis is evidence-oriented: model-generated findings are not automatically accepted simply because the model reports them.

## AI-Powered Change Risk Analysis

TraceMind uses a provider-neutral AI integration approach.

### Supported providers

| Provider | Purpose |
|---|---|
| Ollama | Local AI inference without per-request API charges |
| OpenAI | Optional cloud-based AI inference using an API key |

### Ollama

Ollama allows developers to run supported language models locally.

Example configuration:

```bash
AI_PROVIDER=ollama
OLLAMA_BASE_URL=http://localhost:11434
OLLAMA_MODEL=qwen2.5-coder:7b
```

Download and run a model using Ollama:

```bash
ollama pull qwen2.5-coder:7b
ollama serve
```

Ollama uses the resources available on your local machine. It does not require a paid OpenAI API key.

### OpenAI (Optional)

OpenAI can be configured as an alternative provider.

```bash
AI_PROVIDER=openai
OPENAI_API_KEY=your_api_key
OPENAI_MODEL=gpt-4.1-mini
```

An OpenAI API key and API usage may incur charges according to the provider's pricing.

**Important deployment consideration:** A locally running Ollama instance is accessible to a locally running backend, but a cloud-hosted backend cannot access your computer's `localhost`. Production AI inference requires an appropriately reachable inference endpoint.

### Evidence validation

AI-generated findings are checked against the available patch before acceptance.

The analysis workflow includes:

- Structured model output.
- Added-line evidence validation.
- Finding deduplication.
- Severity and confidence validation.
- Patch preparation limits.
- Secret redaction during patch preparation.
- Explicit AI analysis statuses.

AI output should be treated as an additional review signal, not a guarantee that every bug or security issue will be detected.

---

## Technology Stack

| Layer | Technologies |
|---|---|
| Frontend | React, TypeScript, Vite |
| UI and Visualization | React-based components, React Flow |
| Backend | Java, Spring Boot |
| API | REST API |
| Database | PostgreSQL |
| Data Access | Spring Data JPA, Hibernate |
| AI Integration | Ollama, optional OpenAI |
| Repository Integration | GitHub API |
| Backend Build | Maven |
| Frontend Package Management | npm |
| Testing | JUnit, Spring Boot Test, frontend lint/build checks |
| Deployment | Render |
| Database Hosting | Neon PostgreSQL |

---

## Architecture

TraceMind follows a frontend-backend architecture with a provider-based AI integration.

```text
                 Developer
                     |
                     v
          React + TypeScript Frontend
                     |
                 REST API
                     |
                     v
           Spring Boot Backend
                     |
          +----------+-----------+
          |          |           |
          v          v           v
       GitHub    PostgreSQL   Analysis
        API       Database    Services
                                  |
                       +----------+----------+
                       |                     |
                       v                     v
                Change Risk             Patch
                 Analysis             Preparation
                       |                     |
                       +----------+----------+
                                  |
                                  v
                           AI Integration
                                  |
                       +----------+----------+
                       |                     |
                       v                     v
                     Ollama               OpenAI
                    (Local)              (Optional)
```

### Architecture responsibilities

**Frontend**
- Provides the developer workspace.
- Displays repositories, analysis results, and risk insights.
- Communicates with the backend through REST APIs.

**Backend**
- Handles application logic and API requests.
- Retrieves GitHub repository information.
- Performs repository, dependency, and code analysis.
- Calculates risk scores.
- Coordinates AI-assisted change analysis.

**Database**
- Stores application repository records and related persistent information.

**AI integration**
- Sends prepared code changes to the selected provider.
- Receives structured analysis output.
- Validates findings before including them in the final result.

---

## Getting Started

Follow these steps to run TraceMind locally.

### Prerequisites

Install the following:

- Git
- Java JDK compatible with the backend Maven configuration
- Node.js and npm
- PostgreSQL
- Ollama (optional, for local AI inference)

### 1. Clone the repository

```bash
git clone https://github.com/Aditya957258/TraceMind.git

cd TraceMind
```

### 2. Configure the database

Create a PostgreSQL database and configure its connection details.

Example:

```text
Database: tracemind_db
Username: tracemind_user
Host: localhost
Port: 5432
```

Use environment variables for database credentials rather than committing passwords to the repository.

### 3. Configure backend environment variables

Configure the database, GitHub access, and optional AI provider settings.

See [Environment Configuration](#environment-configuration).

### 4. Start the backend

```bash
cd backend

./mvnw spring-boot:run
```

The backend is expected to run at:

```text
http://localhost:8080
```

### 5. Start the frontend

Open another terminal:

```bash
cd frontend

npm install

npm run dev
```

Open the local URL printed by Vite, usually:

```text
http://localhost:5173
```

### 6. Verify backend health

```bash
curl http://localhost:8080/api/v1/health
```

A healthy response should look like:

```json
{
  "status": "UP",
  "service": "TraceMind API"
}
```

---

## Environment Configuration

Configure environment variables according to your local setup.

### Backend

| Variable | Purpose |
|---|---|
| `SPRING_DATASOURCE_URL` | PostgreSQL JDBC connection URL |
| `SPRING_DATASOURCE_USERNAME` | Database username |
| `SPRING_DATASOURCE_PASSWORD` | Database password |
| `SPRING_JPA_HIBERNATE_DDL_AUTO` | Hibernate schema-management setting |
| `GITHUB_TOKEN` | Optional GitHub API authentication |
| `AI_PROVIDER` | Selects the configured AI provider |
| `OLLAMA_BASE_URL` | Ollama server URL |
| `OLLAMA_MODEL` | Ollama model name |
| `OPENAI_API_KEY` | Optional OpenAI API key |
| `OPENAI_MODEL` | OpenAI model name |

Example local configuration:

```bash
export SPRING_DATASOURCE_URL="jdbc:postgresql://localhost:5432/tracemind_db"
export SPRING_DATASOURCE_USERNAME="tracemind_user"
export SPRING_DATASOURCE_PASSWORD="your_database_password"

export GITHUB_TOKEN="your_github_token"

export AI_PROVIDER="ollama"
export OLLAMA_BASE_URL="http://localhost:11434"
export OLLAMA_MODEL="qwen2.5-coder:7b"
```

For an OpenAI setup, configure the OpenAI variables instead of exposing the key in frontend code.

**Never commit real API keys, database passwords, or access tokens.**

### Frontend

The frontend uses:

```bash
VITE_API_BASE_URL
```

Example:

```bash
VITE_API_BASE_URL=http://localhost:8080/api/v1
```

For production, point this variable to the deployed backend API base URL.

Vite variables prefixed with `VITE_` are exposed to the browser. Never put secrets in them.

---

## API Overview

TraceMind exposes REST endpoints through its Spring Boot backend.

The following are the main application endpoint groups:

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/v1/health` | Check API health |
| GET | `/api/v1/projects` | Retrieve saved repositories |
| POST | `/api/v1/projects` | Add a repository |
| DELETE | `/api/v1/projects/{id}` | Delete a repository |
| GET | `/api/v1/projects/{id}/connection-status` | Check repository connectivity |
| GET | `/api/v1/change-risk/{owner}/{repo}` | Analyze branch or reference changes |
| GET | `/api/v1/code-analysis/{owner}/{repo}` | Retrieve code analysis results |

Change-risk analysis accepts base and head references as query parameters.

Example:

```bash
curl "http://localhost:8080/api/v1/change-risk/Aditya957258/TraceMind?base=main&head=feature-branch"
```

The exact available parameters and response fields should be checked against the current backend implementation.

---

## Testing and Quality

TraceMind uses automated testing and build verification to maintain reliability.

### Backend verification

Run:

```bash
cd backend

./mvnw clean verify
```

This runs the Maven verification lifecycle, including the configured tests and packaging checks.

### Frontend verification

Run:

```bash
cd frontend

npm ci

npm run lint

npm run build
```

These commands verify frontend dependencies, lint rules, TypeScript compilation, and production build output.

### Areas covered by verification

- Repository management.
- Request validation and API error handling.
- Repository connectivity checks.
- Dependency analysis.
- Code analysis.
- Risk scoring.
- Change-risk analysis.
- AI finding evidence validation.
- Frontend linting and production builds.

---

## Security

TraceMind follows several security-conscious implementation practices:

- Sensitive credentials are supplied through environment variables.
- API keys are not intended to be exposed through frontend configuration.
- GitHub repository URLs and API inputs are validated.
- AI findings are checked against available patch evidence.
- Patch preparation applies size limits.
- Secret-like values are redacted during patch preparation.
- AI logs avoid recording raw model output and source-code patches.

**Important:** TraceMind is an evolving developer tool. It should not be treated as a replacement for professional security auditing, code review, automated security scanners, or CI/CD quality gates.

---

## Roadmap

TraceMind is under active development.

Planned areas of improvement include:

- [x] Full-stack application foundation.
- [x] GitHub repository management.
- [x] Repository metadata and structure analysis.
- [x] Dependency analysis.
- [x] Code analysis and risk findings.
- [x] Risk scoring.
- [x] Branch-comparison change-risk analysis.
- [x] AI-assisted diff-aware change analysis implementation.
- [x] Structured AI output and evidence validation.
- [ ] Complete end-to-end production verification of AI change-risk analysis.
- [ ] AI provider settings and configuration management.
- [ ] Deeper dependency-based change-impact analysis.
- [ ] Expanded language and framework support.
- [ ] More comprehensive analysis and integration coverage.
- [ ] Further improvements to deployment observability and reliability.

---

## Project Structure

```text
TraceMind/
│
├── backend/
│   ├── src/
│   │   ├── main/
│   │   │   ├── java/
│   │   │   │   └── com/tracemind/backend/
│   │   │   └── resources/
│   │   └── test/
│   ├── pom.xml
│   └── mvnw
│
├── frontend/
│   ├── src/
│   ├── public/
│   ├── package.json
│   └── vite.config.ts
│
├── .gitignore
└── README.md
```

The structure above is a high-level overview. Additional source files, configuration files, and tests are maintained in their respective directories.

---

## Deployment

The current hosted application uses:

| Component | Platform |
|---|---|
| Frontend | Render |
| Backend API | Render |
| PostgreSQL | Neon |

**Live application:** [https://tracemind-frontend.onrender.com/](https://tracemind-frontend.onrender.com/)

**Backend API:** [https://tracemind-api-aditya-5ivx.onrender.com/api/v1](https://tracemind-api-aditya-5ivx.onrender.com/api/v1)

Hosted AI inference depends on the AI provider and its network configuration. A local Ollama service is not automatically accessible to the deployed backend.

---

## Author

**Aditya Kumar**

Computer Science & Engineering  
Galgotias University

- **GitHub:** [Aditya957258](https://github.com/Aditya957258)
- **LinkedIn:** [Aditya Kumar](https://www.linkedin.com/in/aditya-kumar-aadigupta077/)
- **Portfolio:** [Visit My Portfolio](https://aditya957258.github.io/)
- **LeetCode:** [Aditya Kumar](https://leetcode.com/u/EX36smCFJb/)

---

## License

Unless a license is added to this repository, all rights are reserved by the repository owner. Contact the author before redistributing or using this project beyond applicable GitHub platform permissions.

---

<p align="center">
  <strong>TraceMind — Developer Intelligence</strong><br>
  Making codebases easier to understand, analyze, and improve.
</p>