@echo off
echo ======================================================
echo  DevOps Pipeline Dashboard: GitHub Publishing Script
echo ======================================================
echo.

REM 1. Initialize local repository
echo [1/6] Initializing local Git repository...
git init
if %errorlevel% neq 0 (
    echo.
    echo ERROR: Git is not installed or not in your system PATH.
    echo Please install Git from https://git-scm.com and try again.
    pause
    exit /b
)
echo.

REM 2. Verify and configure identity locally if missing
echo [2/6] Verifying author identity...
git config user.email >nul 2>&1
if %errorlevel% neq 0 (
    echo.
    echo [Identity Setup] Git email is not configured for your environment.
    set /p git_email="Enter your Git/GitHub Email (e.g. name@example.com): "
    git config user.email "%git_email%"
)

git config user.name >nul 2>&1
if %errorlevel% neq 0 (
    echo.
    echo [Identity Setup] Git name is not configured for your environment.
    set /p git_name="Enter your Git/GitHub Name (e.g. John Doe): "
    git config user.name "%git_name%"
)
echo Identity configured successfully.
echo.

REM 3. Stage files
echo [3/6] Staging files...
git add .
echo.

REM 4. Commit files
echo [4/6] Creating initial commit...
git commit -m "feat: initial commit of DevOps Pipeline Dashboard"
if %errorlevel% neq 0 (
    echo.
    echo ERROR: Git commit failed. Trying to force commit...
    git config user.email "dev@devops.com"
    git config user.name "Developer"
    git commit -m "feat: initial commit of DevOps Pipeline Dashboard"
)
echo.

REM 5. Set branch and link remote
echo [5/6] Configuring main branch and remote URL...
git branch -M main
git remote remove origin >nul 2>&1
git remote add origin https://github.com/Sanjay-Hegde16/devops-pipeline-dashboard.git
echo Remote linked: https://github.com/Sanjay-Hegde16/devops-pipeline-dashboard.git
echo.

REM 6. Push to GitHub
echo [6/6] Pushing files to GitHub...
echo Note: If prompted, please authenticate in the browser window that opens.
git push -u origin main
if %errorlevel% neq 0 (
    echo.
    echo ERROR: Push failed. Make sure your GitHub repository is empty and your credentials are correct.
    pause
    exit /b
)
echo.

echo ======================================================
echo  SUCCESS: Project successfully pushed to main branch!
echo ======================================================
echo.
pause
