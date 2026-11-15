(ns easy-cv.core.web-profiles-data
  "Pure profile specs for academic, staff engineer, and research director.")

(def ^:private academic-person
  {:item/tags #{:academic :systems :research :verification}
   :person/name "Dr. Elena Rostova"
   :person/email "elena.rostova@eth-systems.example.org"
   :person/phone "+41 44 632 0100"
   :person/website "https://rostova-lab.example.org"
   :person/location "Zurich, Switzerland"
   :person/summary
   (str "Full Professor of Distributed Systems researching formal "
        "verification, consensus protocols, and deterministic storage.")
   :person/links ["https://github.com/erostova"
                  "https://scholar.google.com/erostova"]})

(def ^:private academic-orgs
  {:eth {:org/name "ETH Zurich" :org/type :school
         :org/location "Zurich, CH" :org/url "https://ethz.ch"}
   :mit {:org/name "MIT CSAIL" :org/type :lab
         :org/location "Cambridge, MA" :org/url "https://csail.mit.edu"}
   :acm {:org/name "ACM SIGOPS" :org/type :community
         :org/location "New York, NY" :org/url "https://sigops.org"}})

(def ^:private academic-history
  [{:org :eth :history/type :work
    :history/title "Full Professor of Distributed Systems"
    :history/subtitle "Department of Computer Science"
    :history/start-date "2022-09" :history/location "Zurich, CH"
    :item/tags #{:academic :systems :verification :advisory}
    :history/description "Lead Systems Verification Group and graduate lab."
    :highlights
    ["Lead 14-person Systems Verification Group across 4 SNSF grants."
     "Built open-source TLA+ and Rust deterministic simulation suite."]}
   {:org :eth :history/type :work
    :history/title "Associate Professor (Tenure Track)"
    :history/subtitle "Department of Computer Science"
    :history/start-date "2019-01" :history/end-date "2022-08"
    :history/location "Zurich, CH"
    :item/tags #{:academic :systems :verification}
    :history/description "Research in fault-tolerant storage and consensus."
    :highlights
    ["Earned tenure with 18 SOSP/OSDI papers and 2 Best Paper Awards."
     "Co-designed Distributed Systems Seminar for 220+ students yearly."]}
   {:org :eth :history/type :work :history/title "Assistant Professor"
    :history/subtitle "Systems Group"
    :history/start-date "2015-09" :history/end-date "2018-12"
    :history/location "Zurich, CH" :item/tags #{:academic :systems}
    :history/description "Launched verification lab and graduate advising."
    :highlights
    ["Established formal consensus verification lab cluster."
     "Supervised first 4 PhD graduates into faculty and staff roles."]}
   {:org :mit :history/type :work
    :history/title "Postdoctoral Research Fellow"
    :history/subtitle "PDOS Group"
    :history/start-date "2013-09" :history/end-date "2015-08"
    :history/location "Cambridge, MA"
    :item/tags #{:academic :systems :verification}
    :history/description "Verified crash-consistency in distributed logs."
    :highlights
    ["Verified crash-consistency invariants for distributed log stores."]}
   {:org :mit :history/type :education
    :history/title "Ph.D. in Computer Science"
    :history/subtitle "Distributed Consensus & Verification"
    :history/start-date "2009-09" :history/end-date "2013-06"
    :history/location "Cambridge, MA" :item/tags #{:academic :verification}
    :highlights
    ["Dissertation: Compositional Safety Proofs for Replicated Logs."]}
   {:org :eth :history/type :education
    :history/title "M.Sc. in Computer Science"
    :history/subtitle "Computer Systems"
    :history/start-date "2007-09" :history/end-date "2009-06"
    :history/location "Zurich, CH" :item/tags #{:academic :systems}
    :highlights ["ETH Medal recipient for outstanding Master thesis."]}
   {:org :acm :history/type :volunteer :history/title "Program Chair"
    :history/subtitle "ACM Symposium on Cloud Computing"
    :history/start-date "2023-01" :history/end-date "2024-12"
    :item/tags #{:academic :systems}
    :highlights
    ["Managed 65-member PC and double-blind artifact evaluation track."]}
   {:org :eth :history/type :volunteer
    :history/title "Faculty Senate Member"
    :history/subtitle "ETH Zurich Governance"
    :history/start-date "2021-01" :item/tags #{:academic}
    :highlights
    ["Chaired Open-Science Data and Reproducibility Policy committee."]}])

(def ^:private academic-skills
  {:dist {:skill/name "Distributed Systems" :skill/category "Architecture"
          :skill/level "Expert" :item/tags #{:systems :advisory}}
   :tlap {:skill/name "TLA+" :skill/category "Verification"
          :skill/level "Expert" :item/tags #{:verification :advisory}}
   :rust {:skill/name "Rust" :skill/category "Language"
          :skill/level "Expert" :item/tags #{:systems :verification}}
   :clj  {:skill/name "Clojure" :skill/category "Language"
          :skill/level "Advanced" :item/tags #{:systems}}
   :cons {:skill/name "Consensus Protocols" :skill/category "Systems"
          :skill/level "Expert" :item/tags #{:systems :academic}}
   :form {:skill/name "Formal Methods" :skill/category "Research"
          :skill/level "Expert" :item/tags #{:verification :academic}}})

(def ^:private academic-projects
  [{:project/name "VeriRaft"
    :project/description
    "Mechanized TLA+ and Rust proof harness for Raft reconfiguration."
    :project/url "https://github.com/erostova/veriraft"
    :project/start-date "2020-03"
    :item/tags #{:systems :verification :advisory}
    :skills [:tlap :rust :cons]}
   {:project/name "SimGridLab"
    :project/description
    "Deterministic network fault injector for distributed databases."
    :project/url "https://github.com/erostova/simgridlab"
    :project/start-date "2022-01"
    :item/tags #{:systems :verification :academic}
    :skills [:dist :rust :clj]}])

(def ^:private academic-docs
  [{:document/name "Deterministic Simulation for Replicated State Machines"
    :document/type :publication :document/date "2024-10"
    :document/venue "ACM SOSP" :document/citekey "rostova2024dsm"
    :document/doi "10.1145/3600001.3600042"
    :document/authors ["E. Rostova" "M. Weber"]
    :item/tags #{:academic :systems :verification :advisory}}
   {:document/name "Compositional Liveness in Geo-Distributed Logs"
    :document/type :publication :document/date "2021-07"
    :document/venue "USENIX OSDI" :document/citekey "rostova2021liveness"
    :document/doi "10.5555/3488766.3488799"
    :document/authors ["E. Rostova" "L. Bauer"]
    :item/tags #{:academic :systems}}
   {:document/name "Keynote: Formal Proofs in Production Storage"
    :document/type :talk :document/date "2024-06"
    :document/venue "USENIX ATC" :document/citekey "rostova2024keynote"
    :item/tags #{:academic :systems :advisory}}
   {:document/name "ERC Consolidator Grant — Verified Cloud Storage"
    :document/type :diploma :document/date "2023-03"
    :document/venue "European Research Council"
    :document/citekey "rostova2023erc"
    :item/tags #{:academic :verification}}])

(def ^:private academic-hobbies
  [{:hobby/name "Alpine Mountaineering"
    :hobby/description "High-altitude traverses across Valais Alps."
    :item/tags #{:academic}}
   {:hobby/name "Chamber Cello"
    :hobby/description "Weekly string quartet rehearsals in Zurich."
    :item/tags #{:academic}}])

(def ^:private academic-configs
  [{:cv/id :academic-full :cv/title "Academic Full CV"
    :cv/section-order [:work :education :documents :projects
                       :volunteer :skills :hobbies]
    :cv/style {:theme :executive-serif :layout :single-column
               :font {:heading "Computer Modern" :body "Computer Modern"
                      :mono "LM Mono"}}
    :cv/rules {}}
   {:cv/id :industry-advisory :cv/title "Systems Advisory Brief"
    :cv/section-order [:work :projects :documents :skills :education]
    :cv/style {:theme :modern-minimal :layout :two-column-sidebar
               :font {:heading "Inter" :body "Inter"
                      :mono "IBM Plex Mono"}}
    :cv/rules {:tags-any #{:systems :verification :advisory}
               :exclude-types #{:volunteer :hobbies}
               :max-items {:documents 2 :projects 2}}
    :cv/summary-override
    (str "Distributed systems advisor specializing in consensus "
         "verification and storage reliability.")}])

(def ^:private staff-person
  {:item/tags #{:systems :cloud :architecture :oss :speaker}
   :person/name "Marcus Chen"
   :person/email "marcus.chen@edge-infra.example.org"
   :person/phone "+1 415 555 0192"
   :person/website "https://marcuschen.example.org"
   :person/location "San Francisco, CA"
   :person/summary
   (str "Staff Software Engineer building global anycast edge routing, "
        "eBPF packet pipelines, and multi-tenant control planes.")
   :person/links ["https://github.com/mchen-sys"
                  "https://linkedin.com/in/mchen-sys"]})

(def ^:private staff-orgs
  {:cf   {:org/name "Cloudflare" :org/type :company
          :org/location "San Francisco, CA" :org/url "https://cloudflare.com"}
   :pf   {:org/name "PacketForge Inc." :org/type :company
          :org/location "Seattle, WA"
          :org/url "https://packetforge.example.org"}
   :uw   {:org/name "University of Washington" :org/type :school
          :org/location "Seattle, WA"
          :org/url "https://cs.washington.edu"}
   :cncf {:org/name "Cloud Native Computing Foundation"
          :org/type :community :org/location "San Francisco, CA"
          :org/url "https://cncf.io"}})

(def ^:private staff-history
  [{:org :cf :history/type :work :history/title "Staff Software Engineer"
    :history/subtitle "Core Edge Networking"
    :history/start-date "2022-04" :history/location "San Francisco, CA"
    :item/tags #{:systems :cloud :architecture :speaker}
    :history/description "Technical lead for global Anycast L4 edge."
    :highlights
    ["Architected zero-downtime eBPF L4 balancer serving 45M req/s."
     "Led 6-team RFC process for multi-region Anycast control plane."]}
   {:org :cf :history/type :work :history/title "Senior Software Engineer"
    :history/subtitle "Edge Proxy Platform"
    :history/start-date "2019-10" :history/end-date "2022-03"
    :history/location "San Francisco, CA"
    :item/tags #{:systems :cloud :architecture}
    :history/description "Performance and runtime safety for edge proxies."
    :highlights
    ["Reduced tail p99 proxy latency by 42% with zero-copy buffers."
     "Mentored 8 engineers across Rust and Go runtime migrations."]}
   {:org :cf :history/type :work :history/title "Software Engineer II"
    :history/subtitle "Traffic Telemetry"
    :history/start-date "2017-07" :history/end-date "2019-09"
    :history/location "San Francisco, CA" :item/tags #{:systems :cloud}
    :history/description "Built high-volume telemetry and canary pipelines."
    :highlights
    ["Built ClickHouse ingestion pipeline handling 2B events/hour."
     "Automated canary rollback checks cutting incident MTTR by 60%."]}
   {:org :pf :history/type :work :history/title "Backend Software Engineer"
    :history/subtitle "Core Services"
    :history/start-date "2015-06" :history/end-date "2017-06"
    :history/location "Seattle, WA" :item/tags #{:systems :cloud}
    :history/description "Built distributed rate-limiter and service mesh."
    :highlights
    ["Shipped distributed rate-limiter and gRPC service mesh MVP."]}
   {:org :uw :history/type :education
    :history/title "B.Sc. in Computer Science"
    :history/subtitle "Systems & Networking"
    :history/start-date "2011-09" :history/end-date "2015-05"
    :history/location "Seattle, WA" :item/tags #{:systems}
    :highlights
    ["Magna Cum Laude; capstone in kernel-bypass networking."]}
   {:org :cncf :history/type :volunteer
    :history/title "CNCF Maintainer & Mentor"
    :history/subtitle "LFX Mentorship Program"
    :history/start-date "2021-03" :item/tags #{:oss :cloud :systems}
    :highlights
    ["Maintainer on eBPF observability tooling; mentored 5 fellows."]}])

(def ^:private staff-skills
  {:rust {:skill/name "Rust" :skill/category "Language"
          :skill/level "Expert" :item/tags #{:systems :oss}}
   :go   {:skill/name "Go" :skill/category "Language"
          :skill/level "Expert" :item/tags #{:cloud :oss}}
   :ebpf {:skill/name "eBPF" :skill/category "Systems"
          :skill/level "Expert" :item/tags #{:systems :speaker}}
   :kern {:skill/name "Linux Kernel Networking" :skill/category "Infra"
          :skill/level "Advanced" :item/tags #{:systems :architecture}}
   :dist {:skill/name "Distributed Systems" :skill/category "Architecture"
          :skill/level "Expert" :item/tags #{:architecture :cloud}}
   :k8s  {:skill/name "Kubernetes" :skill/category "Infra"
          :skill/level "Advanced" :item/tags #{:cloud :oss}}})

(def ^:private staff-projects
  [{:project/name "ebpf-ringtrace"
    :project/description
    "Zero-overhead XDP/eBPF packet latency tracer for Linux clusters."
    :project/url "https://github.com/mchen-sys/ebpf-ringtrace"
    :project/start-date "2021-05"
    :item/tags #{:systems :oss :speaker}
    :skills [:rust :ebpf :kern]}
   {:project/name "anycast-sim"
    :project/description
    "Topology simulator validating BGP drain safety before rollouts."
    :project/url "https://github.com/mchen-sys/anycast-sim"
    :project/start-date "2023-02"
    :item/tags #{:systems :architecture :cloud}
    :skills [:go :dist]}])

(def ^:private staff-docs
  [{:document/name "Zero-Downtime eBPF Upgrades at Global Edge Scale"
    :document/type :talk :document/date "2024-03"
    :document/venue "KubeCon + CloudNativeCon"
    :document/citekey "chen2024kubecon"
    :item/tags #{:systems :oss :speaker}}
   {:document/name "Lock-Free Connection Tracking in XDP"
    :document/type :publication :document/date "2023-08"
    :document/venue "Cloudflare Engineering Blog"
    :document/citekey "chen2023xdp"
    :document/authors ["M. Chen"]
    :item/tags #{:systems :architecture :speaker}}
   {:document/name "Safe Control Planes for Multi-Region Proxies"
    :document/type :talk :document/date "2022-11"
    :document/venue "QCon San Francisco" :document/citekey "chen2022qcon"
    :item/tags #{:cloud :architecture :speaker}}])

(def ^:private staff-hobbies
  [{:hobby/name "Gravel Cycling"
    :hobby/description "Marin Headlands endurance rides and bikepacking."
    :item/tags #{:oss}}
   {:hobby/name "Mechanical Keyboards"
    :hobby/description "Split ergonomic PCB design and QMK firmware."
    :item/tags #{:oss}}])

(def ^:private staff-configs
  [{:cv/id :staff-architecture :cv/title "Staff Systems Architecture CV"
    :cv/section-order [:work :projects :skills :education
                       :documents :volunteer :hobbies]
    :cv/style {:theme :compact-ats :layout :two-column-sidebar
               :font {:heading "Inter" :body "Inter"
                      :mono "IBM Plex Mono"}}
    :cv/rules {:tags-any #{:systems :architecture :cloud}}}
   {:cv/id :oss-speaker :cv/title "Open Source & Speaker Bio"
    :cv/section-order [:documents :projects :volunteer :work :skills]
    :cv/style {:theme :swiss-grid :layout :single-column
               :font {:heading "Merriweather" :body "Source Sans 3"
                      :mono "JetBrains Mono"}}
    :cv/rules {:tags-any #{:oss :speaker :systems}
               :exclude-types #{:hobbies}
               :max-items {:work 3}}}])

(def ^:private director-person
  {:item/tags #{:ai :research :leadership :nlp :benchmarks}
   :person/name "Dr. Kenji Takahashi"
   :person/email "kenji.takahashi@ai-institute.example.org"
   :person/phone "+1 206 555 0148"
   :person/website "https://ktakahashi-ai.example.org"
   :person/location "Seattle, WA"
   :person/summary
   (str "Principal Research Director leading open-weight reasoning, "
        "scientific code synthesis, and evaluation benchmarks.")
   :person/links ["https://github.com/ktakahashi"
                  "https://arxiv.org/a/takahashi_k_1"]})

(def ^:private director-orgs
  {:ai2 {:org/name "Allen Institute for AI" :org/type :lab
         :org/location "Seattle, WA" :org/url "https://allenai.org"}
   :stanford {:org/name "Stanford University" :org/type :school
              :org/location "Stanford, CA"
              :org/url "https://cs.stanford.edu"}
   :utokyo {:org/name "University of Tokyo" :org/type :school
            :org/location "Tokyo, JP"
            :org/url "https://www.u-tokyo.ac.jp"}
   :acl {:org/name "Association for Computational Linguistics"
         :org/type :community :org/location "Stroudsburg, PA"
         :org/url "https://aclweb.org"}})

(def ^:private director-history
  [{:org :ai2 :history/type :work
    :history/title "Principal Research Director"
    :history/subtitle "Open Reasoning & Science Division"
    :history/start-date "2023-01" :history/location "Seattle, WA"
    :item/tags #{:ai :research :leadership :benchmarks}
    :history/description "Direct multi-team open scientific AI division."
    :highlights
    ["Direct 28-researcher org shipping open-data reasoning models."
     "Secured $12M multi-institution compute & benchmark partnership."]}
   {:org :ai2 :history/type :work
    :history/title "Senior Research Scientist"
    :history/subtitle "Semantic Scholar & NLP"
    :history/start-date "2019-06" :history/end-date "2022-12"
    :history/location "Seattle, WA"
    :item/tags #{:ai :research :nlp :benchmarks}
    :history/description "Scaled scientific retrieval and pretraining."
    :highlights
    ["Co-created scientific retrieval benchmark with 12k+ citations."
     "Scaled multi-node PyTorch training pipeline across 512 GPUs."]}
   {:org :ai2 :history/type :work :history/title "Research Scientist"
    :history/subtitle "Natural Language Understanding"
    :history/start-date "2016-09" :history/end-date "2019-05"
    :history/location "Seattle, WA" :item/tags #{:ai :research :nlp}
    :history/description "Structured question answering on science corpora."
    :highlights
    ["Published 9 NeurIPS/ACL/EMNLP papers on scientific QA."
     "Built reproducible evaluation harness adopted by 40+ labs."]}
   {:org :stanford :history/type :education
    :history/title "Ph.D. in Computer Science"
    :history/subtitle "Artificial Intelligence Lab"
    :history/start-date "2011-09" :history/end-date "2016-06"
    :history/location "Stanford, CA" :item/tags #{:ai :research :nlp}
    :highlights
    ["Thesis on grounded semantic parsing for scientific literature."]}
   {:org :utokyo :history/type :education
    :history/title "B.Sc. in Information Science"
    :history/subtitle "Faculty of Science"
    :history/start-date "2007-04" :history/end-date "2011-03"
    :history/location "Tokyo, JP" :item/tags #{:ai :research}
    :highlights
    ["Dean's Award for undergraduate machine learning research."]}
   {:org :acl :history/type :volunteer :history/title "Workshop Organizer"
    :history/subtitle "Open Science & Reproducible NLP"
    :history/start-date "2022-01" :history/end-date "2024-12"
    :item/tags #{:ai :research :leadership}
    :highlights
    ["Organized 3 annual NeurIPS/ACL workshops with 400+ attendees."]}
   {:org :acl :history/type :volunteer :history/title "Senior Area Chair"
    :history/subtitle "ACL & EMNLP Program Committees"
    :history/start-date "2021-01" :item/tags #{:ai :research :leadership}
    :highlights
    ["Coordinated 45 reviewers on reasoning & evaluation tracks."]}])

(def ^:private director-skills
  {:py   {:skill/name "Python" :skill/category "Language"
          :skill/level "Expert" :item/tags #{:ai :research}}
   :pt   {:skill/name "PyTorch" :skill/category "Framework"
          :skill/level "Expert" :item/tags #{:ai :research}}
   :llm  {:skill/name "Large Language Models" :skill/category "AI"
          :skill/level "Expert" :item/tags #{:ai :leadership}}
   :dist {:skill/name "Distributed Training" :skill/category "Systems"
          :skill/level "Advanced" :item/tags #{:ai :research}}
   :eval {:skill/name "Evaluation Benchmarks" :skill/category "Research"
          :skill/level "Expert" :item/tags #{:benchmarks :research}}
   :clj  {:skill/name "Clojure" :skill/category "Language"
          :skill/level "Intermediate" :item/tags #{:research}}})

(def ^:private director-projects
  [{:project/name "open-eval-suite"
    :project/description
    "Contamination-checked reproducible benchmark harness for reasoning."
    :project/url "https://github.com/ktakahashi/open-eval-suite"
    :project/start-date "2022-06"
    :item/tags #{:ai :research :benchmarks}
    :skills [:py :eval :llm]}
   {:project/name "sciparse-corpus"
    :project/description
    "Open-license structured scientific paper dataset and parser."
    :project/url "https://github.com/ktakahashi/sciparse-corpus"
    :project/start-date "2020-01"
    :item/tags #{:ai :research :nlp}
    :skills [:py :pt :dist]}])

(def ^:private director-docs
  [{:document/name "Open-Weight Reasoning with Transparent Data Lineage"
    :document/type :publication :document/date "2024-09"
    :document/venue "NeurIPS" :document/citekey "takahashi2024open"
    :document/authors ["K. Takahashi" "S. Patel"]
    :item/tags #{:ai :research :benchmarks}}
   {:document/name "Invited Talk: Benchmarks Beyond Goodhart's Law"
    :document/type :talk :document/date "2024-05"
    :document/venue "ICLR" :document/citekey "takahashi2024iclr"
    :item/tags #{:ai :research :benchmarks}}
   {:document/name "ACL Outstanding Paper Award — Scientific QA"
    :document/type :diploma :document/date "2020-07"
    :document/venue "ACL" :document/citekey "takahashi2020award"
    :item/tags #{:ai :research :nlp}}])

(def ^:private director-hobbies
  [{:hobby/name "Pour-Over Coffee Roasting"
    :hobby/description "Small-batch single-origin roasting and cupping."
    :item/tags #{:research}}
   {:hobby/name "Go (Baduk)"
    :hobby/description "Amateur 3-dan club play and endgame studies."
    :item/tags #{:research}}])

(def ^:private director-configs
  [{:cv/id :director-leadership
    :cv/title "Research Director Executive CV"
    :cv/section-order [:work :documents :projects :volunteer
                       :education :skills :hobbies]
    :cv/style {:theme :executive-serif :layout :two-column-sidebar
               :font {:heading "Merriweather" :body "Source Sans 3"
                      :mono "JetBrains Mono"}}
    :cv/rules {}}
   {:cv/id :research-publications
    :cv/title "Selected Research & Talks"
    :cv/section-order [:documents :work :projects :education :skills]
    :cv/style {:theme :modern-minimal :layout :single-column
               :font {:heading "Inter" :body "Inter"
                      :mono "IBM Plex Mono"}}
    :cv/rules {:tags-any #{:research :ai :benchmarks}
               :exclude-types #{:volunteer :hobbies}}}])

(def core-profile-specs
  "Map of academic, staff engineer, and research director profile specs."
  {:academic-prof
   {:person academic-person :orgs academic-orgs :history academic-history
    :skills academic-skills :projects academic-projects
    :documents academic-docs :hobbies academic-hobbies
    :configs academic-configs}
   :staff-multi-role
   {:person staff-person :orgs staff-orgs :history staff-history
    :skills staff-skills :projects staff-projects
    :documents staff-docs :hobbies staff-hobbies
    :configs staff-configs}
   :research-director
   {:person director-person :orgs director-orgs :history director-history
    :skills director-skills :projects director-projects
    :documents director-docs :hobbies director-hobbies
    :configs director-configs}})
