package org.jawata.mcp.execution;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * First names for the hires of one conversation (Sprint 28h, Stage 24, D55): two project managers read as "Claudia" and "James" instead of
 * "pm" and "pm", so a person can tell them apart and say which one to stop.
 *
 * <p>A conversation is named by a key, the id of the caller that issues the hires. The names of one key come in a fixed order that depends only
 * on the key, so the same conversation replayed shows the same names, and no name repeats inside a conversation until the list is used up;
 * after that a name carries a number ("Claudia 2"), so it stays unique.</p>
 */
public final class HireNames {

    /** The names, shipped with the engine. Their count and the step below share no factor, so every name is reached before any repeats. */
    private static final List<String> LIST = List.of(
        "Claudia", "James", "Marta", "Joe", "Ines", "Tomas", "Greta", "Pavel", "Lena", "Omar",
        "Sofia", "Henrik", "Amara", "Luca", "Nadia", "Felix", "Yara", "Viktor", "Elena", "Ravi",
        "Hanna", "Diego", "Mira", "Anton", "Leila", "Bruno", "Petra", "Karim", "Alma", "Stefan",
        "Noor", "Emil", "Zoe", "Marek", "Ida", "Jonas", "Selma", "Rafael", "Vera", "Oskar",
        "Aaron", "Adele", "Adrian", "Agnes", "Ahmed", "Aiko", "Alan", "Albert", "Alexei", "Alice", "Alina", "Amelia", "Amir", "Anders",
        "Andrea", "Angela", "Anika", "Anna", "Arjun", "Armin", "Arthur", "Astrid", "Aurora", "Ava",
        "Bastian", "Beatrice", "Benedikt", "Benjamin", "Bianca", "Birgit", "Bjorn", "Boris", "Brigitte",
        "Camille", "Carla", "Carlos", "Carmen", "Caroline", "Cecilia", "Cedric", "Celine", "Charles", "Charlotte", "Chiara", "Christian",
        "Clara", "Clemens", "Colin", "Cora", "Cyrus",
        "Dagmar", "Dana", "Daniel", "Daria", "David", "Deborah", "Denis", "Dora", "Dorothea", "Dylan",
        "Edith", "Edmund", "Eduardo", "Eleni", "Elias", "Elif", "Elisa", "Ella", "Elsa", "Emma", "Enzo", "Erik", "Erika", "Esther", "Eva",
        "Evelyn", "Ewa",
        "Fabian", "Farah", "Fatima", "Federico", "Fiona", "Florian", "Francesca", "Frank", "Frida",
        "Gabriel", "Gabriela", "Gael", "Gerda", "Gianna", "Gideon", "Giulia", "Gustav",
        "Hana", "Hans", "Hasan", "Heidi", "Helena", "Helga", "Hugo", "Hiro",
        "Ibrahim", "Igor", "Ilse", "Imani", "Ingrid", "Irene", "Isabel", "Isaac", "Ivan", "Ivana",
        "Jacob", "Jana", "Jasmin", "Jasper", "Javier", "Jelena", "Jens", "Jessica", "Joana", "Johanna", "Jorge", "Josef", "Julia", "Julian",
        "Justus",
        "Kai", "Kamila", "Karin", "Karl", "Katarina", "Kemal", "Kenji", "Klara", "Konrad", "Kristina", "Kurt",
        "Laila", "Lara", "Laura", "Lea", "Leo", "Leon", "Leona", "Lia", "Liam", "Lila", "Linus", "Lisa", "Lorenz", "Lotte", "Louis", "Lucia",
        "Ludwig", "Luisa", "Lukas", "Lydia",
        "Magda", "Magnus", "Malik", "Manuel", "Marco", "Margit", "Maria", "Marian", "Marina", "Mario", "Markus", "Martin", "Mateo", "Matilda",
        "Matthias", "Maya", "Mehmet", "Melanie", "Mia", "Michael", "Milan", "Milena", "Mona", "Moritz", "Mustafa",
        "Nabil", "Nadir", "Nele", "Nelly", "Nico", "Nikita", "Nils", "Nina", "Noah", "Nora", "Norbert",
        "Odette", "Olaf", "Olga", "Olivia", "Orla", "Oscar", "Otto",
        "Pablo", "Paola", "Patrick", "Paula", "Pedro", "Philipp", "Pia", "Pilar", "Piotr",
        "Quentin", "Quinn",
        "Rahel", "Rami", "Rebecca", "Regina", "Reinhard", "Remy", "Renata", "Rhea", "Richard", "Rita", "Robert", "Rosa", "Rosalie", "Rudolf",
        "Ruth",
        "Sabine", "Sami", "Samira", "Samuel", "Sandra", "Sara", "Sasha", "Saskia", "Sebastian", "Serena", "Sergei", "Silvia", "Simon", "Sina",
        "Sonja", "Stella", "Sven", "Svenja",
        "Tamara", "Tara", "Tatiana", "Teresa", "Theo", "Theresa", "Thomas", "Tilda", "Tim", "Tobias", "Tonia", "Tristan",
        "Ulf", "Ulrike", "Uma", "Urs", "Ursula",
        "Valentina", "Valerie", "Vanessa", "Viola", "Vivian", "Vlad",
        "Walter", "Wanda", "Wilhelm", "Wolfgang",
        "Xavier", "Ximena",
        "Yannick", "Yasmin", "Yuki", "Yusuf", "Yvonne",
        "Zane", "Zara", "Zelda", "Zeno");

    private static final int STEP = 7;

    private static final HireNames SHARED = new HireNames();

    private final Map<String, Integer> given = new HashMap<>();

    /** The one set of names of this engine, which the hire registry draws from. */
    public static HireNames shared() {
        return SHARED;
    }

    /** The next name of this conversation: never one already given to it, and the same sequence every time for the same key. */
    public synchronized String assign(String conversationKey) {
        String key = conversationKey == null ? "" : conversationKey;
        int count = given.merge(key, 1, Integer::sum) - 1;
        int size = names().size();
        int start = Math.floorMod(key.hashCode(), size);
        String name = names().get((start + count * STEP) % size);
        int round = count / size;
        return round == 0 ? name : name + " " + (round + 1);
    }

    /**
     * Forgets what was given to this conversation (28hb-227), so its next name is the first name of its sequence again; the sequence of any
     * other key does not move. The registry calls it when the person sends a message to the chat, so a chat's hires read as the same few names
     * message after message and not as ever new ones.
     */
    public synchronized void restart(String conversationKey) {
        given.remove(conversationKey == null ? "" : conversationKey);
    }

    /** The names this set draws from, in their fixed order: hundreds, all different ignoring case. */
    public List<String> names() {
        return LIST;
    }
}
