# Créer un programme d'entraînement

Un programme est un **simple fichier texte** (`.txt`) qu'on écrit à la main ou qu'on fait écrire par une IA.
L'appli Android le lit, change la résistance toute seule à chaque étape et vous dit d'accélérer ou de ralentir.
Un réglage **Intensité −/+** permet de rendre tout le programme plus dur ou plus facile sans modifier le fichier.

## 1. Le format en 30 secondes

```
# Nom : Mon programme
résistance ; durée ; rpm conseillé ; texte
```

- **1 ligne = 1 étape**, dans l'ordre où elles s'enchaînent.
- Les valeurs sont séparées par `;`. La virgule `,` et la tabulation marchent aussi.
- Les espaces autour des valeurs sont ignorés : `8;1:30;90` et `8 ; 1:30 ; 90` sont identiques.

## 2. Les 4 champs d'une étape

| # | Champ | Obligatoire | Valeurs acceptées | Exemples |
|---|---|---|---|---|
| 1 | **Résistance** | oui | nombre entier de **1 à 15** | `3`, `12` |
| 2 | **Durée** | oui | `minutes:secondes` ou un nombre de **secondes** (1 s à 4 h) | `2:30`, `0:45`, `90` |
| 3 | **Rpm conseillé** | oui | tours de pédale par minute, de **0 à 200**. `0` = rythme libre | `70`, `95`, `0` |
| 4 | **Texte** | non | court message affiché pendant l'étape (il peut contenir des virgules) | `Sprint`, `Côte, reste assis` |

Repères pour le rpm (la cadence) :

| Rpm | Sensation |
|---|---|
| 50 – 65 | lent et appuyé : côtes, force |
| 70 – 85 | rythme d'endurance confortable |
| 90 – 110 | rapide : sprints, cardio |

Repères pour la résistance : **1 – 4** facile (échauffement, récupération), **5 – 9** moyen, **10 – 15** dur (côtes, sprints courts).

## 3. Les lignes spéciales

| Ligne | Effet |
|---|---|
| `# Nom : Intervalles 25 min` | donne le nom affiché dans l'appli (sinon « Programme ») |
| `# n'importe quel texte` | commentaire, ignoré |
| ligne vide | ignorée |
| ```` ``` ```` | ignorée : on peut coller telle quelle la réponse d'une IA qui met son texte dans un bloc de code |

## 4. Exemple complet

```
# Nom : Intervalles 22 min
# Échauffement
3 ; 5:00 ; 75 ; Échauffement
# 4 sprints avec récupération
9 ; 0:45 ; 95 ; Sprint 1
3 ; 1:15 ; 70 ; Récup
9 ; 0:45 ; 95 ; Sprint 2
3 ; 1:15 ; 70 ; Récup
10 ; 0:45 ; 95 ; Sprint 3
3 ; 1:15 ; 70 ; Récup
10 ; 0:45 ; 95 ; Sprint 4
3 ; 1:15 ; 70 ; Récup
# Côte puis retour au calme
12 ; 2:00 ; 65 ; Grosse côte assise
4 ; 3:00 ; 0 ; Récup, rythme libre
2 ; 4:00 ; 60 ; Retour au calme
```

Deux programmes prêts à l'emploi sont dans ce dossier : [debutant-20min.txt](debutant-20min.txt) et [intervalles-25min.txt](intervalles-25min.txt).

## 5. Utiliser le programme dans l'appli

1. Connectez le vélo avec **Connecter**.
2. Dans la carte **PROGRAMME**, chargez le programme :
   - **Fichier** : choisir le `.txt` sur le téléphone ;
   - **Coller** : copier d'abord le texte (par exemple la réponse d'une IA), puis appuyer sur **Coller**.
3. L'appli affiche le nom, le nombre d'étapes, la durée totale et la 1re étape.
4. Réglez l'**intensité** si besoin (voir plus bas), puis appuyez sur **▶ Démarrer** : l'écran du programme s'ouvre.

### L'écran du programme

Il s'ouvre au démarrage (**← Retour** pour revenir à l'écran principal, **Voir le programme** pour y retourner ; le programme continue) :

- **Progression** : temps effectué / total et un graphique détaillé :
  - axe du bas = **temps** (graduations en minutes), axe gauche = **résistance** (0 à 15) ;
  - une barre par étape avec son niveau écrit dessus : passées en gris, en cours en violet vif, à venir en violet atténué ;
  - **puissance prévue** en pointillés orange et **puissance réelle** en trait orange plein (axe droit, en watts) ;
  - trait blanc = maintenant ;
- **Étape en cours** : numéro, texte, **résistance**, **temps restant dans l'étape** avec sa barre, et l'étape suivante ;
- **Rythme** : la grande consigne, votre cadence et l'objectif ;
- **⏸ Pause / ▶ Reprendre** et **■ Arrêter** ;
- **Détails de la séance** : temps effectué et restant, puissance prévue pour l'étape, puissance actuelle et moyenne,
  énergie faite / prévue (kcal), cadence, vitesse, résistance lue sur la console, cardio,
  **% du temps dans le bon rythme**, nombre et durée des pauses ;
- **Intensité** (voir plus bas) ;
- **Liste des étapes** : n°, texte, durée, résistance, rpm et watts prévus ; l'étape en cours est encadrée.

La puissance est **estimée** à partir de la résistance et de la cadence (la console du vélo 500 ne la mesure pas).
Pour une étape « rythme libre », l'estimation prévue suppose 75 tr/min.

### Pause

- **⏸ Pause** fige le programme (temps et étape) ; **▶ Reprendre** le relance.
- **Pause automatique** : si vous ne pédalez plus pendant **5 secondes** (ou si le vélo n'envoie plus de données),
  le programme se met en pause avec un bip, et **reprend tout seul** dès que vous pédalez.
  Au démarrage, si le vélo est connecté et que vous ne pédalez pas encore, le programme démarre directement en pause
  et attend que vous commenciez. (Sans vélo connecté, il n'y a pas de pause automatique : le programme suit l'horloge.)
- Une pause manuelle ne reprend pas toute seule : il faut appuyer sur **▶ Reprendre**.

La résistance change **toute seule** au début de chaque étape, avec un **bip**.
La consigne de rythme compare votre cadence au rpm conseillé, avec **3 tr/min** de marge :

| Affichage | Quand |
|---|---|
| **▲ ACCÉLÈRE** (orange) | cadence < rpm conseillé − 3 |
| **▼ RALENTIS** (rouge) | cadence > rpm conseillé + 3 |
| **✔ BON RYTHME** (vert) | entre les deux |
| Rythme libre | rpm conseillé = `0` |

### Intensité : tout le programme plus dur ou plus facile

Les boutons **Intensité − / +** ajoutent ou retirent des niveaux à **toutes** les étapes
(sur l'écran principal avant le départ, ou sur l'écran du programme pendant la séance).
Exemple avec **+2** : une étape écrite `10` se fait en 12, une récup `3` en 5. Les valeurs restent entre 1 et 15.
Pendant la séance, le changement s'applique tout de suite à l'étape en cours et à toutes les suivantes.
L'intensité revient à 0 quand on charge un autre programme.

Autres règles :

- les boutons **−** / **+** de la carte Résistance changent seulement l'étape en cours, jusqu'à l'étape suivante ;
- **■ Arrêter** arrête le programme (la connexion au vélo reste active).

## 6. Si le programme est refusé

L'appli indique la **ligne** fautive et la raison :

| Message | Cause | Correction |
|---|---|---|
| `il faut au moins 3 valeurs séparées par ;` | il manque la durée ou le rpm | `8 ; 1:30 ; 90` |
| `résistance hors de 1-15` | résistance `0` ou `16` et plus | mettre entre 1 et 15 |
| `durée invalide` | durée `0`, négative ou de plus de 4 h | `0:30` minimum 1 seconde |
| `rpm hors de 0-200` | rpm négatif ou trop grand | `0` à `200` |
| `For input string: …` | un champ contient des lettres (`8 niveaux`, `2 min`) | uniquement des nombres : `8`, `2:00` |
| `Aucune étape trouvée` | fichier vide ou uniquement des commentaires | ajouter au moins une étape |

## 7. Prompt à donner à une IA

Copiez ce texte dans ChatGPT, Claude, Gemini… en remplaçant l'objectif, puis utilisez **Coller** dans l'appli :

```
Crée un programme d'entraînement pour vélo d'appartement Domyos (résistance de 1 à 15).
Objectif : <ex. 30 min, brûler des graisses, niveau débutant>.
Réponds UNIQUEMENT avec le texte du fichier, sans explication, dans ce format exact :
- 1re ligne : # Nom : <nom du programme>
- puis une ligne par étape : résistance ; durée mm:ss ; rpm conseillé ; texte court
- résistance : nombre entier de 1 à 15
- durée : mm:ss (par exemple 1:30)
- rpm conseillé : nombre entier entre 50 et 110, ou 0 pour un rythme libre
- texte : 1 à 4 mots
- commence par un échauffement facile et finis par un retour au calme
Exemple de ligne : 8 ; 1:30 ; 90 ; Sprint
```
