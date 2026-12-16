# Publie une nouvelle version de l'appli Android : .\publier.ps1 "Ce qui a changé"
# Augmente le numéro de version, compile, enregistre le code sur GitHub et crée la « Release »
# que le bouton « Mettre à jour » de l'appli télécharge.
param([string]$Notes = "Améliorations")
$ErrorActionPreference = "Continue"  # git écrit sur stderr même quand tout va bien : on teste les codes de sortie
Set-Location $PSScriptRoot

Remove-Item build\DomyosTest.apk -ErrorAction SilentlyContinue
if (-not (Test-Path debug.keystore)) {
    throw "debug.keystore introuvable : sans la même clé, le téléphone refusera la mise à jour."
}
$version = [int](Get-Content version.txt -TotalCount 1) + 1
Set-Content version.txt $version

& .\build.ps1
if (-not (Test-Path build\DomyosTest.apk)) { throw "compilation échouée" }

# chemins explicites : photos, journaux et APK de Decathlon du dossier ne doivent jamais partir sur GitHub
git -C .. add android windows programmes README.md .gitignore
git commit -m "Android version $version : $Notes"
if ($LASTEXITCODE) { throw "git commit a échoué" }
git push
if ($LASTEXITCODE) { throw "git push a échoué" }
gh release create "v$version" build\DomyosTest.apk --title "Version $version" --notes $Notes
if ($LASTEXITCODE) { throw "gh release create a échoué" }
Write-Host "Version $version publiée : dans l'appli, Détails > Mettre à jour (ou relancer l'appli)."
