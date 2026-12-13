#include <jni.h>
#include <fst/arcsort.h>
#include <map>
#include <sstream>

namespace giga_edge {
static FstRulePtr BuildLauncherRule(const std::string& grammar) {
    auto rule = std::make_unique<fst::StdVectorFst>();
    rule->SetStart(rule->AddState());
    std::map<std::pair<int, int>, int> transitions;
    std::istringstream lines(grammar);
    std::string phrase;
    int index = 0;
    while (std::getline(lines, phrase)) {
        int state = rule->Start();
        for (unsigned char ch : phrase) {
            auto [edge, added] = transitions.try_emplace({state, ch}, -1);
            if (added) {
                edge->second = rule->AddState();
                rule->AddArc(state, fst::StdArc(ch, 0, fst::StdArc::Weight::One(), edge->second));
            }
            state = edge->second;
        }
        for (char digit : std::to_string(index++)) {
            int next = rule->AddState();
            rule->AddArc(state, fst::StdArc(0, digit, fst::StdArc::Weight::One(), next));
            state = next;
        }
        rule->SetFinal(state, fst::StdArc::Weight::One());
    }
    fst::ArcSort(rule.get(), fst::ILabelCompare<fst::StdArc>());
    return std::make_shared<FstRuleImpl>(std::move(rule));
}

extern "C" JNIEXPORT jint JNICALL Java_dev_omalauncher_voice_EdgeNative_match(
    JNIEnv* env, jobject, jstring grammar, jstring phrase) {
    try {
        auto read = [env](jstring value) {
            const char* text = env->GetStringUTFChars(value, nullptr);
            if (!text) throw std::bad_alloc();
            std::string result(text);
            env->ReleaseStringUTFChars(value, text);
            return result;
        };
        static const auto rule = BuildLauncherRule(read(grammar));
        const auto results = rule->ApplyAll(read(phrase), 2);
        return results.size() == 1 ? std::stoi(results.front()) : -1;
    } catch (...) {
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), "GigaEdge FST");
        return -1;
    }
}
}
