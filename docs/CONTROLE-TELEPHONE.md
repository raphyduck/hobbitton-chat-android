# Contrôle du téléphone (protocole 2)

Un agent peut prendre la main sur l'écran du téléphone pendant une durée convenue. Rien ne s'ouvre
sans l'accord de la personne sur le téléphone. Le contrat côté serveur est dans
`hobbitton-kit/docs/controle-telephone.md`.

## Ce qu'il faut sur le téléphone

1. **Accepter la demande** : la notification « Contrôle du téléphone » porte Accepter et Refuser.
   Refuser ne fait rien ouvrir. Une demande non traitée expire avec son échéance.
2. **Activer le service d'accessibilité** : Réglages, Accessibilité, « Contrôle du téléphone ».
   Sans lui, chaque commande répond `service_desactive`. Android demande cette activation à la main :
   l'application ne peut pas l'accorder seule.
3. **Autorisations Android** : « Modifier les réglages système » (luminosité, veille, volume) et
   « Accès à la politique de notification » (ne pas déranger). Accordées à la main, comme le service.
4. **Écriture sécurisée** (`reglage_ecrire` sur `secure`) : une fois, en Wi-Fi, depuis un ordinateur
   relié en USB ou en débogage sans fil : `adb shell pm grant at.hobbitton.chat android.permission.WRITE_SECURE_SETTINGS`.
   Elle est conservée à la mise à jour de l'app et perdue à la désinstallation. Sans elle :
   `permission_manquante:WRITE_SECURE_SETTINGS`.

## En 4G ou en VPN

L'ADB sans fil ne marche qu'en Wi-Fi (limite d'Android). Hors Wi-Fi, tout passe par l'application, sur
sa WebSocket sortante, sous la même portée `controle` : rien de nouveau à accepter. Le contrôle répond
partout où le téléphone a du réseau, VPN compris.

Sous un VPN qui ne se laisse pas contourner, le relais LAN ne marche que si le VPN exclut l'application ou
laisse passer le réseau local : sinon `tcp_open` répond « le VPN actif bloque le réseau local ». Il faut
alors exclure Hobbitton Chat du VPN, ou autoriser le réseau local dans ses réglages.

## Arrêter le contrôle

- Le bouton **Arrêter** de la notification de contrôle reprend la main : le téléphone envoie `fermer`
  avec la raison `arret_titulaire`, lisible côté serveur (`/etat`, champ `fin`).
- À l'échéance, le contrôle se ferme seul.
- Une coupure réseau ou un changement de Wi-Fi **ne ferme pas** le contrôle : son échéance tient.

## Limites

- Les gestes aux coordonnées passent par la dernière capture ; un écran qui a changé répond `ecran_change`.
- Sous Android 11 (API 30), toute commande d'écran répond `service_desactive`, comme sans service d'accessibilité.
- Les réglages Wi-Fi, Bluetooth, avion, données, NFC et localisation ne se changent pas sans droits
  root : `non_permis_sans_root`.
- Deux captures à moins d'une seconde d'écart sont refusées (`capture_trop_rapide`).
- Une capture trop lourde pour la trame est réduite (qualité, puis taille) jusqu'à passer sous la limite ; elle n'est jamais tronquée.

## Commandes ajoutées (protocole 2)

- `reglage_ecrire` forme brute `{espace: system|secure, cle, valeur}` (chaîne ou nombre, 256 caractères au plus) :
  écrit une clé de `system` ou `secure`. Refusées : `global`, les clés d'accessibilité, de clavier et
  d'écouteurs de notifications (`cle_interdite`), les réglages sans root. Renvoie `{ok, espace, cle}`.
  L'ancienne forme `{nom, valeur}` ne change pas.
- `ouvrir_intention` `{action: voir|principal|reglages_appli|notifications_appli, uri?, paquet?, activite?}` :
  lance une page précise d'une application ou une page de réglages. `principal`, `reglages_appli` et `notifications_appli` exigent `paquet` (sans lui, `argument_absent:paquet`). `voir` exige une `uri` (schémas
  `file`, `content`, `intent`, `tel`, `sms`… refusés). Exige le service d'accessibilité et l'écran
  déverrouillé. Renvoie `{ok: true}`.
- `etat_appareil` `{}` : `app` (version, code, service, écran, permissions), `batterie` (niveau, en charge,
  source), `reseau` (type wifi|cellulaire|ethernet|aucun|inconnu, vpn, valide, mesure). Sans service
  d'accessibilité ni écran déverrouillé requis.

## Journal

Le téléphone ne garde ni le texte saisi, ni les images, ni le contenu des nœuds : seule la longueur
d'une saisie est retenue dans le journal côté serveur. Les nouvelles commandes n'y écrivent ni valeur
ni URI.
