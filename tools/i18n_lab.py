"""Generate resources for the standalone read-only Lab APK."""
import sys
from pathlib import Path
from i18n import LANGS, esc

TEXT = {
    'readonly': 'Solo lettura|Read only|Solo lectura|Nur lesen|Só leitura|Lecture seule|Salt okunur|Tylko odczyt',
    'signals': 'Veicolo|Vehicle|Vehículo|Fahrzeug|Veículo|Véhicule|Araç|Pojazd',
    'permissions': 'Permessi|Permissions|Permisos|Berechtigungen|Permissões|Autorisations|İzinler|Uprawnienia',
    'signatures': 'Certificati|Certificates|Certificados|Zertifikate|Certificados|Certificats|Sertifikalar|Certyfikaty',
    'refresh': 'Ripeti|Refresh|Actualizar|Aktualisieren|Repetir teste|Actualiser|Yenile|Powtórz',
    'saved': 'Rapporto salvato|Report saved|Informe guardado|Bericht gespeichert|Relatório guardado|Rapport enregistré|Rapor kaydedildi|Zapisano raport',
    'failed': 'Errore di salvataggio|Save failed|Error al guardar|Speichern fehlgeschlagen|Erro ao guardar|Échec de l’enregistrement|Kayıt hatası|Błąd zapisu',
    'missing': 'Non disponibile|Unavailable|No disponible|Nicht verfügbar|Indisponível|Indisponible|Kullanılamıyor|Niedostępne',
    'blocked': 'Negato|Denied|Denegado|Verweigert|Negada|Refusée|Reddedildi|Odmowa',
    'granted': 'Concesso|Granted|Concedido|Erteilt|Concedida|Accordée|Verildi|Przyznano',
    'waiting': 'Lettura…|Reading…|Leyendo…|Lese…|A ler…|Lecture…|Okunuyor…|Odczyt…',
    'unsupported': 'SWI69 non rilevato|SWI69 not detected|SWI69 no detectado|SWI69 nicht erkannt|SWI69 não detetado|SWI69 non détecté|SWI69 algılanmadı|Nie wykryto SWI69',
    'note': 'La lettura non conferma il controllo.|Read access does not confirm control.|La lectura no confirma el control.|Leserechte bestätigen keine Steuerung.|A leitura não confirma que os comandos funcionem.|La lecture ne confirme pas le contrôle.|Okuma erişimi kontrolü doğrulamaz.|Odczyt nie potwierdza sterowania.',
    'timeout': 'Tempo scaduto|Timed out|Tiempo agotado|Zeitüberschreitung|Tempo esgotado|Délai dépassé|Zaman aşımı|Przekroczono czas',
    'exit_lab': 'Esci|Exit|Salir|Beenden|Sair|Quitter|Çıkış|Wyjdź',
}
for i, lang in enumerate(LANGS):
    target = Path(sys.argv[1]) / ('values' if lang == 'en' else 'values-' + lang)
    target.mkdir(parents=True, exist_ok=True)
    lines = ['<resources>']
    for k, translations in TEXT.items():
        values = translations.split('|')
        assert len(values) == len(LANGS), k
        lines.append(f'    <string name="{k}">{esc(values[i])}</string>')
    (target / 'strings.xml').write_text('\n'.join(lines + ['</resources>']))
