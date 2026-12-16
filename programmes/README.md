# Programmes d'entraînement

Un programme est un simple fichier texte (`.txt`). Une ligne = une étape :

```
résistance ; durée ; rpm conseillé ; texte
```

| Champ | Valeurs | Exemple |
|---|---|---|
| résistance | 1 à 15 | `8` |
| durée | `mm:ss` ou un nombre de secondes | `2:30` ou `150` |
| rpm conseillé | 0 à 200 (`0` = pas de consigne) | `90` |
| texte | facultatif, affiché pendant l'étape | `Sprint` |

- Séparateur : `;` (la virgule et la tabulation marchent aussi).
- Les lignes qui commencent par `#` sont des commentaires. `# Nom : …` donne le nom du programme.
- Pendant l'étape, l'appli affiche **▲ ACCÉLÈRE** sous le rpm conseillé − 5, **▼ RALENTIS** au-dessus du rpm conseillé + 5, sinon **✔ BON RYTHME**.

Exemple complet :

```
# Nom : Débutant 20 min
3 ; 4:00 ; 70 ; Échauffement
7 ; 2:00 ; 75 ; Petite côte
2 ; 3:00 ; 60 ; Retour au calme
```

Dans l'appli Android : **Charger un fichier** (ou copier le texte puis **Coller**), puis **▶ Démarrer**.

## Prompt à donner à une IA

```
Crée un programme d'entraînement pour vélo d'appartement Domyos (résistance 1 à 15).
Objectif : <ex. 30 min, brûler des graisses, niveau débutant>.
Réponds UNIQUEMENT avec le texte du fichier, dans ce format exact :
- 1re ligne : # Nom : <nom du programme>
- puis une ligne par étape : résistance ; durée mm:ss ; rpm conseillé ; texte court
- résistance entier de 1 à 15, rpm entier entre 50 et 110 (0 si libre)
- commence par un échauffement et finis par un retour au calme
Exemple de ligne : 8 ; 1:30 ; 90 ; Sprint
```
