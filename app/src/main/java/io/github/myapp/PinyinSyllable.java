package io.github.myapp;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 标准汉语拼音音节校验（纯 Java，无 Android 依赖）。
 *
 * <p>只接受标准汉语拼音音节：可带一个标准声调符号（如 {@code chóng}、{@code nǚ}、{@code lǜ}），
 * 不标调视为轻声；不接受数字声调（{@code chong2}）、用 {@code v} 代替 {@code ü}、
 * 非拼音字母组合或声调标错位置（如 {@code hào}）。
 */
public final class PinyinSyllable {

    private PinyinSyllable() {}

    private static final String PLAIN_VOWELS = "aeiouü";

    /** 按 PLAIN_VOWELS 顺序每 4 个一组：一声、二声、三声、四声。 */
    private static final String TONE_VOWELS =
            "āáǎà" + "ēéěè" + "īíǐì" + "ōóǒò" + "ūúǔù" + "ǖǘǚǜ";

    private static final Set<String> SYLLABLES = new HashSet<String>(Arrays.asList((
            "a ai an ang ao " +
            "ba bai ban bang bao bei ben beng bi bian biao bie bin bing bo bu " +
            "ca cai can cang cao ce cen ceng cha chai chan chang chao che chen cheng chi " +
            "chong chou chu chuai chuan chuang chui chun chuo ci cong cou cu cuan cui cun cuo " +
            "da dai dan dang dao de dei den deng di dia dian diao die ding diu dong dou du " +
            "duan dui dun duo " +
            "e ei en eng er " +
            "fa fan fang fei fen feng fo fou fu " +
            "ga gai gan gang gao ge gei gen geng gong gou gu gua guai guan guang gui gun guo " +
            "ha hai han hang hao he hei hen heng hong hou hu hua huai huan huang hui hun huo " +
            "ji jia jian jiang jiao jie jin jing jiong jiu ju juan jue jun " +
            "ka kai kan kang kao ke ken keng kong kou ku kua kuai kuan kuang kui kun kuo " +
            "la lai lan lang lao le lei leng li lia lian liang liao lie lin ling liu lo long " +
            "lou lu luan lun luo lü lüe " +
            "ma mai man mang mao me mei men meng mi mian miao mie min ming miu mo mou mu " +
            "na nai nan nang nao ne nei nen neng ni nian niang niao nie nin ning niu nong nou " +
            "nu nuan nun nuo nü nüe " +
            "o ou " +
            "pa pai pan pang pao pei pen peng pi pian piao pie pin ping po pou pu " +
            "qi qia qian qiang qiao qie qin qing qiong qiu qu quan que qun " +
            "ran rang rao re ren reng ri rong rou ru ruan rui run ruo " +
            "sa sai san sang sao se sen seng sha shai shan shang shao she shei shen sheng shi " +
            "shou shu shua shuai shuan shuang shui shun shuo si song sou su suan sui sun suo " +
            "ta tai tan tang tao te teng ti tian tiao tie ting tong tou tu tuan tui tun tuo " +
            "wa wai wan wang wei wen weng wo wu " +
            "xi xia xian xiang xiao xie xin xing xiong xiu xu xuan xue xun " +
            "ya yan yang yao ye yi yin ying yo yong you yu yuan yue yun " +
            "za zai zan zang zao ze zei zen zeng zha zhai zhan zhang zhao zhe zhei zhen " +
            "zheng zhi zhong zhou zhu zhua zhuai zhuan zhuang zhui zhun zhuo zi zong zou zu " +
            "zuan zui zun zuo").split(" ")));

    /**
     * 是否是标准汉语拼音音节（可带一个标准声调符号；不标调视为轻声）。
     *
     * @param text 括号内候选文本，null/空串返回 false
     */
    public static boolean isValid(String text) {
        if (text == null || text.isEmpty()) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        StringBuilder base = new StringBuilder();
        int tonePos = -1;
        int toneCount = 0;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            int t = TONE_VOWELS.indexOf(c);
            if (t >= 0) {
                toneCount++;
                tonePos = base.length();
                base.append(PLAIN_VOWELS.charAt(t / 4));
            } else if ((c >= 'a' && c <= 'z') || PLAIN_VOWELS.indexOf(c) >= 0) {
                base.append(c);
            } else {
                return false;
            }
        }
        if (toneCount > 1) return false;
        String syllable = base.toString();
        if (!SYLLABLES.contains(syllable)) return false;
        return toneCount == 0 || tonePos == expectedTonePos(syllable);
    }

    /**
     * 标准标调位置：按 a &gt; o &gt; e &gt; i &gt; u &gt; ü 的顺序找；
     * i 和 u 同时出现时标在后面那个（iu 标 u、ui 标 i）；ou 标 o，ie/üe 标 e。
     */
    private static int expectedTonePos(String syllable) {
        int a = syllable.indexOf('a');
        if (a >= 0) return a;
        int o = syllable.indexOf('o');
        if (o >= 0) return o;
        int e = syllable.indexOf('e');
        if (e >= 0) return e;
        int i = syllable.indexOf('i');
        int u = syllable.indexOf('u');
        if (i >= 0 && u >= 0) return Math.max(i, u);
        if (i >= 0) return i;
        if (u >= 0) return u;
        return syllable.indexOf('ü');
    }
}
