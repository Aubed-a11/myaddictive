package bj.myaddictive.media.config;

import bj.myaddictive.live.domain.Chaine;
import bj.myaddictive.live.repository.ChaineRepository;
import bj.myaddictive.media.domain.Album;
import bj.myaddictive.media.domain.Article;
import bj.myaddictive.media.repository.AlbumRepository;
import bj.myaddictive.media.repository.ArticleRepository;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Derniere passe au demarrage, apres tous les imports de l'ancien site :
 *
 * 1) Textes : retire les barres obliques laissees devant les apostrophes et guillemets
 *    par l'ancienne base (ex. « DE L\'OR » devient « DE L'OR ») dans les articles,
 *    chaines et albums.
 *
 * 2) Photos : donne a chaque media sa vraie photo, d'apres resources/legacy/photos_medias.json
 *    (calcule a partir des fichiers reels de l'ancien site) :
 *    - artistes / chaines dont la photo etait l'image generique de l'ancien site :
 *      leur photo reelle, sinon la pochette de leur titre le plus recent, sinon le visuel
 *      d'un article qui leur est consacre ;
 *    - albums : leur pochette ;
 *    - clips video sans miniature, ou dont la video YouTube a ete supprimee : miniature
 *      YouTube, sinon pochette du titre ou photo de l'artiste.
 *    Une image ajoutee depuis le back-office (adresse /api/...) n'est jamais remplacee.
 *
 * Idempotent : seuls les elements qui changent sont enregistres.
 */
@Component
@Order(50)
public class CorrecteurPhotosMedias implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(CorrecteurPhotosMedias.class);
    private static final Pattern ECHAPPEMENT = Pattern.compile("\\\\+(['\"])");

    private final ArticleRepository articleRepository;
    private final ChaineRepository chaineRepository;
    private final AlbumRepository albumRepository;
    private final ObjectMapper mapper = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    public CorrecteurPhotosMedias(ArticleRepository articleRepository, ChaineRepository chaineRepository,
                                  AlbumRepository albumRepository) {
        this.articleRepository = articleRepository;
        this.chaineRepository = chaineRepository;
        this.albumRepository = albumRepository;
    }

    private record PhotoArticle(Long id, String titreContient, String imageUrl) {}
    private record PhotoChaine(String nom, String imageUrl) {}
    private record PhotoAlbum(String sourceLegacyId, String titre, String imageUrl) {}
    private record Fichier(List<PhotoArticle> articles, List<PhotoChaine> chaines, List<PhotoAlbum> albums) {}

    @Override
    public void run(String... args) {
        try {
            nettoyerTextes();
        } catch (Exception e) {
            log.warn("Nettoyage des textes ignore : {}", e.getMessage());
        }
        try {
            appliquerPhotos();
        } catch (Exception e) {
            log.warn("Correction des photos ignoree : {}", e.getMessage());
        }
    }

    static String propre(String s) {
        return s == null ? null : ECHAPPEMENT.matcher(s).replaceAll("$1");
    }

    private void nettoyerTextes() {
        int articles = 0, chaines = 0, albums = 0;
        for (Article a : articleRepository.findAll()) {
            boolean change = false;
            if (!Objects.equals(a.getTitre(), propre(a.getTitre()))) { a.setTitre(propre(a.getTitre())); change = true; }
            if (!Objects.equals(a.getChapo(), propre(a.getChapo()))) { a.setChapo(propre(a.getChapo())); change = true; }
            if (!Objects.equals(a.getContenu(), propre(a.getContenu()))) { a.setContenu(propre(a.getContenu())); change = true; }
            if (!Objects.equals(a.getArtisteLie(), propre(a.getArtisteLie()))) { a.setArtisteLie(propre(a.getArtisteLie())); change = true; }
            if (!Objects.equals(a.getAuteur(), propre(a.getAuteur()))) { a.setAuteur(propre(a.getAuteur())); change = true; }
            if (change) { articleRepository.save(a); articles++; }
        }
        for (Chaine c : chaineRepository.findAll()) {
            boolean change = false;
            if (!Objects.equals(c.getNom(), propre(c.getNom()))) { c.setNom(propre(c.getNom())); change = true; }
            if (!Objects.equals(c.getDescription(), propre(c.getDescription()))) { c.setDescription(propre(c.getDescription())); change = true; }
            if (change) { chaineRepository.save(c); chaines++; }
        }
        for (Album al : albumRepository.findAll()) {
            boolean change = false;
            if (!Objects.equals(al.getTitre(), propre(al.getTitre()))) { al.setTitre(propre(al.getTitre())); change = true; }
            if (!Objects.equals(al.getArtiste(), propre(al.getArtiste()))) { al.setArtiste(propre(al.getArtiste())); change = true; }
            if (!Objects.equals(al.getLabel(), propre(al.getLabel()))) { al.setLabel(propre(al.getLabel())); change = true; }
            if (change) { albumRepository.save(al); albums++; }
        }
        log.info("Textes nettoyes (apostrophes) : {} article(s), {} chaine(s), {} album(s).", articles, chaines, albums);
    }

    /** Une image choisie depuis le back-office (servie par notre API) ne doit jamais etre ecrasee. */
    private static boolean remplacable(String actuelle) {
        return actuelle == null || actuelle.isBlank() || actuelle.startsWith("http");
    }

    private void appliquerPhotos() throws Exception {
        ClassPathResource ressource = new ClassPathResource("legacy/photos_medias.json");
        if (!ressource.exists()) return;
        Fichier f;
        try (InputStream in = ressource.getInputStream()) {
            f = mapper.readValue(in, Fichier.class);
        }

        int articles = 0;
        if (f.articles() != null) {
            for (PhotoArticle p : f.articles()) {
                if (p.id() == null || p.imageUrl() == null) continue;
                Article a = articleRepository.findById(p.id()).orElse(null);
                if (a == null || a.getTitre() == null) continue;
                if (p.titreContient() != null && !a.getTitre().toLowerCase().contains(p.titreContient().toLowerCase())) continue;
                if (!remplacable(a.getImageUrl()) || p.imageUrl().equals(a.getImageUrl())) continue;
                a.setImageUrl(p.imageUrl());
                articleRepository.save(a);
                articles++;
            }
        }

        int chaines = 0;
        if (f.chaines() != null) {
            Map<String, String> parNom = new HashMap<>();
            for (PhotoChaine p : f.chaines()) {
                if (p.nom() != null && p.imageUrl() != null) parNom.putIfAbsent(p.nom().trim().toLowerCase(), p.imageUrl());
            }
            for (Chaine c : chaineRepository.findAll()) {
                if (c.getNom() == null) continue;
                String url = parNom.get(c.getNom().trim().toLowerCase());
                if (url == null || url.equals(c.getImageUrl()) || !remplacable(c.getImageUrl())) continue;
                c.setImageUrl(url);
                chaineRepository.save(c);
                chaines++;
            }
        }

        int albums = 0;
        if (f.albums() != null) {
            Map<String, String> parSource = new HashMap<>();
            Map<String, String> parTitre = new HashMap<>();
            for (PhotoAlbum p : f.albums()) {
                if (p.imageUrl() == null) continue;
                if (p.sourceLegacyId() != null) parSource.put(p.sourceLegacyId(), p.imageUrl());
                if (p.titre() != null) parTitre.putIfAbsent(p.titre().trim().toLowerCase(), p.imageUrl());
            }
            for (Album al : albumRepository.findAll()) {
                String url = al.getSourceLegacyId() != null ? parSource.get(al.getSourceLegacyId()) : null;
                if (url == null && al.getTitre() != null) url = parTitre.get(al.getTitre().trim().toLowerCase());
                if (url == null || url.equals(al.getImageUrl()) || !remplacable(al.getImageUrl())) continue;
                al.setImageUrl(url);
                albumRepository.save(al);
                albums++;
            }
        }
        log.info("Photos des medias : {} clip(s)/article(s), {} chaine(s), {} album(s) mis a jour.", articles, chaines, albums);
    }
}
