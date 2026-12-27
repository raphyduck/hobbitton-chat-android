# Contrôle du téléphone (protocole 2)

Un agent peut lire l'écran d'appairage du débogage sans fil pendant une durée convenue, pour que le kit
puisse s'appairer en ADB. Rien ne s'ouvre sans l'accord de la personne sur le téléphone. Depuis le 22/12/2026,
le contrôle ne fait qu'une chose : lire le dialogue d'appairage (`arbre`). Le contrat côté serveur est dans
`hobbitton-kit/docs/controle-telephone.md` (PR hobbitton-kit #662).

## Ce qu'il faut sur le téléphone

1. **Accepter la demande** : la notification « Contrôle du téléphone » porte Accepter et Refuser.
   Refuser ne fait rien ouvrir. Une demande non traitée expire avec son échéance.
2. **Activer le service d'accessibilité** : Réglages, Accessibilité, « Contrôle du téléphone ».
   Il ne sert qu'à lire le dialogue d'appairage. Sans lui, la lecture répond `service_desactive`. Android
   demande cette activation à la main : l'application ne peut pas l'accorder seule.
3. **Écriture sécurisée** (`WRITE_SECURE_SETTINGS`) : accordée une fois par le kit, qui la consolide
   lui-même. Elle sert à réactiver le débogage sans fil (voir plus bas). Elle est conservée à la mise à
   jour de l'app et perdue à la désinstallation.

## En 4G ou en VPN

Le contrôle répond partout où le téléphone a du réseau, VPN compris, sur la WebSocket sortante de
l'application, sous la portée `controle`. Le débogage sans fil (ADB) ne marche qu'en Wi-Fi : hors Wi-Fi
le kit ne peut donc pas s'y connecter, et c'est normal.

## ADB sans fil

Quand le contrôle est ouvert sur un Wi-Fi, l'application lit le port du débogage sans fil sur sa propre
adresse (service `_adb-tls-connect._tcp`) et l'annonce au kit dans le bloc `wifi` (`adb_port`, `adb_actif`).
Si le débogage sans fil est coupé alors que les options développeur sont ouvertes et que l'écriture
sécurisée est accordée, l'application le réactive. Le kit remet sa connexion à zéro quand l'adresse ou le
port change. Une valeur que Android masque arrive `null`, jamais en texte.

Sous un VPN qui ne se laisse pas contourner, le relais LAN ne marche que si le VPN exclut l'application ou
laisse passer le réseau local : sinon `tcp_open` répond « le VPN actif bloque le réseau local ». Il faut
alors exclure Hobbitton Chat du VPN, ou autoriser le réseau local dans ses réglages.

## Arrêter le contrôle

- Le bouton **Arrêter** de la notification reprend la main : le téléphone envoie `fermer`
  avec la raison `arret_titulaire`, lisible côté serveur (`/etat`, champ `fin`).
- À l'échéance, le contrôle se ferme seul.
- Une coupure réseau ou un changement de Wi-Fi **ne ferme pas** le contrôle : son échéance tient.

## Limites

- Sous Android 11 (API 30), `arbre` répond `service_desactive`, comme sans service d'accessibilité.
- Le service ne fait ni geste, ni capture, ni saisie : il ne peut pas agir sur l'écran.

## Commandes

- `arbre` `{max_noeuds?}` : l'arbre de la fenêtre active (paquet, activité, nœuds : id, classe, texte,
  description, ressource, bornes, cliquable, éditable, défilable, coché, focus). C'est la seule commande
  d'écran servie. Exige le service d'accessibilité et l'écran déverrouillé.
- Toute autre commande d'écran (capture, gestes, saisie, touches, réglages, applis, intentions, état de
  l'appareil) répond `commande_retiree:<nom>`, même si le service d'accessibilité est actif et l'écran déverrouillé. Retirées le
  22/12/2026, avec la PR hobbitton-kit #662 : le kit ne les envoie plus.

## Journal

Le téléphone ne garde ni le texte du dialogue, ni le contenu des nœuds.
